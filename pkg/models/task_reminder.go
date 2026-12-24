// Vikunja is a to-do list application to facilitate your life.
// Copyright 2018-present Vikunja and contributors. All rights reserved.
//
// This program is free software: you can redistribute it and/or modify
// it under the terms of the GNU Affero General Public License as published by
// the Free Software Foundation, either version 3 of the License, or
// (at your option) any later version.
//
// This program is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
// GNU Affero General Public License for more details.
//
// You should have received a copy of the GNU Affero General Public License
// along with this program.  If not, see <https://www.gnu.org/licenses/>.

package models

import (
	"encoding/json"
	"fmt"
	"time"

	"code.vikunja.io/api/pkg/config"
	"code.vikunja.io/api/pkg/cron"
	"code.vikunja.io/api/pkg/db"
	"code.vikunja.io/api/pkg/events"
	"code.vikunja.io/api/pkg/log"
	"code.vikunja.io/api/pkg/notifications"
	"code.vikunja.io/api/pkg/user"
	"code.vikunja.io/api/pkg/utils"

	"xorm.io/builder"
	"xorm.io/xorm"
)

// ReminderRelation represents the date attribute of the task which a period based reminder relates to
type ReminderRelation string

// All valid ReminderRelations
const (
	ReminderRelationDueDate   ReminderRelation = `due_date`
	ReminderRelationStartDate ReminderRelation = `start_date`
	ReminderRelationEndDate   ReminderRelation = `end_date`
)

// TaskReminder holds a reminder on a task.
// If RelativeTo and the assciated date field are defined, then the attribute Reminder will be computed.
// If RelativeTo is missing, than Reminder must be given.
type TaskReminder struct {
	ID     int64 `xorm:"bigint autoincr not null unique pk" json:"-"`
	TaskID int64 `xorm:"bigint not null INDEX" json:"-"`
	// The absolute time when the user wants to be reminded of the task.
	Reminder time.Time `xorm:"DATETIME not null INDEX 'reminder'" json:"reminder"`
	Created  time.Time `xorm:"created not null" json:"-"`
	// A period in seconds relative to another date argument. Negative values mean the reminder triggers before the date. Default: 0, tiggers when RelativeTo is due.
	RelativePeriod int64 `xorm:"bigint null" json:"relative_period"`
	// The name of the date field to which the relative period refers to.
	RelativeTo ReminderRelation `xorm:"varchar(50) null" json:"relative_to"`
}

// TableName returns a pretty table name
func (TaskReminder) TableName() string {
	return "task_reminders"
}

type taskUser struct {
	Task       *Task      `xorm:"extends"`
	User       *user.User `xorm:"extends"`
	IsAssignee bool
}

const dbTimeFormat = `2006-01-02 15:04:05`

//nolint:gocyclo
func getTaskUsersForTasks(s *xorm.Session, taskIDs []int64, cond builder.Cond) (taskUsers []*taskUser, err error) {
	if len(taskIDs) == 0 {
		return
	}

	taskUsers = []*taskUser{}
	taskMap := make(map[int64]*Task, len(taskIDs))
	err = s.In("id", taskIDs).Find(&taskMap)
	if err != nil {
		return
	}

	projectIDs := []int64{}
	for _, task := range taskMap {
		projectIDs = append(projectIDs, task.ProjectID)
	}
	projects := make(map[int64]*Project)
	err = s.In("id", projectIDs).Find(&projects)
	if err != nil {
		return
	}

	// user_id -> project_id -> has read access
	userPermissionOnProject := make(map[int64]map[int64]bool)

	// First hit per (task, user) wins, so assignees must be appended first.
	seen := make(map[int64]map[int64]struct{})
	appendUser := func(taskID int64, u *user.User, isAssignee bool) (err error) {
		if u == nil {
			return
		}
		task, hasTask := taskMap[taskID]
		if !hasTask {
			return
		}
		if seen[taskID] == nil {
			seen[taskID] = make(map[int64]struct{})
		}
		if _, exists := seen[taskID][u.ID]; exists {
			return
		}
		seen[taskID][u.ID] = struct{}{}

		userProjects, has := userPermissionOnProject[u.ID]
		if !has {
			userPermissionOnProject[u.ID] = make(map[int64]bool)
			userProjects = userPermissionOnProject[u.ID]
		}
		_, projectExists := userProjects[task.ProjectID]
		if !projectExists {
			p, exists := projects[task.ProjectID]
			if !exists {
				return
			}

			userProjects[task.ProjectID] = p.isOwner(u)

			if !p.isOwner(u) {
				userProjects[task.ProjectID], err = p.checkPermission(s, u, PermissionRead, PermissionWrite, PermissionAdmin)
				if err != nil {
					return err
				}
			}
		}

		if !userProjects[task.ProjectID] {
			return
		}

		taskUsers = append(taskUsers, &taskUser{Task: task, User: u, IsAssignee: isAssignee})

		return
	}

	type userWithTask struct {
		TaskID    int64
		user.User `xorm:"extends"`
	}

	notBot := builder.Or(
		builder.IsNull{"users.bot_owner_id"},
		builder.Eq{"users.bot_owner_id": 0},
	)

	conditions := []builder.Cond{
		builder.In("tasks.id", taskIDs),
		builder.Eq{"users.status": user.StatusActive},
		notBot,
		taskNotDeletedCond("tasks"),
	}
	if cond != nil {
		conditions = append(conditions, cond)
	}

	assigneeConds := []builder.Cond{
		builder.In("task_assignees.task_id", taskIDs),
		builder.Eq{"users.status": user.StatusActive},
		notBot,
	}
	if cond != nil {
		assigneeConds = append(assigneeConds, cond)
	}

	assignees := []*TaskAssigneeWithUser{}
	err = s.Table("task_assignees").
		Select("DISTINCT task_assignees.task_id, users.id, users.name, users.username, users.email, users.email_reminders_enabled, users.overdue_tasks_reminders_enabled, users.overdue_tasks_reminders_time, users.language, users.timezone, users.created, users.updated").
		Join("INNER", "users", "task_assignees.user_id = users.id").
		Where(builder.And(assigneeConds...)).
		Find(&assignees)
	if err != nil {
		return
	}

	for i := range assignees {
		err = appendUser(assignees[i].TaskID, &assignees[i].User, true)
		if err != nil {
			return
		}
	}

	creators := []*userWithTask{}
	err = s.Table("tasks").
		Select("DISTINCT tasks.id AS task_id, users.id, users.name, users.username, users.email, users.email_reminders_enabled, users.overdue_tasks_reminders_enabled, users.overdue_tasks_reminders_time, users.language, users.timezone, users.created, users.updated").
		Join("INNER", "users", "tasks.created_by_id = users.id").
		Where(builder.And(conditions...)).
		Find(&creators)
	if err != nil {
		return
	}

	for _, creator := range creators {
		err = appendUser(creator.TaskID, &creator.User, false)
		if err != nil {
			return
		}
	}

	subscriptions, err := GetSubscriptionsForEntities(s, SubscriptionEntityTask, taskIDs)
	if err != nil {
		return nil, err
	}

	subscriberIDs := []int64{}
	for _, subs := range subscriptions {
		for _, sub := range subs {
			subscriberIDs = append(subscriberIDs, sub.UserID)
		}
	}

	if len(subscriberIDs) == 0 {
		return
	}

	subscriberCond := []builder.Cond{
		builder.In("id", subscriberIDs),
		notBot,
	}
	if cond != nil {
		subscriberCond = append(subscriberCond, cond)
	}

	subscribers, err := user.GetUsersByCond(s, builder.And(subscriberCond...))
	if err != nil {
		return nil, err
	}

	for taskID, subs := range subscriptions {
		for _, sub := range subs {
			u, has := subscribers[sub.UserID]
			if !has {
				continue
			}
			err = appendUser(taskID, u, false)
			if err != nil {
				return
			}
		}
	}

	return
}

// ReminderCatchUpWindow is how far back the cron sends reminders that came due
// while the server was not running: a laptop that was asleep, a container that
// was stopped overnight. The reminder query already loads this far back to
// cover every time zone, so catching up costs no extra query, and each reminder
// is sent once however often the window is scanned.
const ReminderCatchUpWindow = 12 * time.Hour

// isReminderDue reports whether a reminder is due in this run: now or in the
// next minute, or missed within the catch-up window.
func isReminderDue(reminder, now time.Time) bool {
	return !reminder.Before(now.Add(-ReminderCatchUpWindow)) && reminder.Before(now.Add(time.Minute))
}

// reminderFiring identifies one firing of a reminder: a repeating task's next
// occurrence has another time, so it counts as a new one.
type reminderFiring struct {
	taskID int64
	due    int64
}

// sentReminders holds what a user was already reminded of.
type sentReminders struct {
	firings map[reminderFiring]struct{}
	// When a task's reminder was sent, for notifications stored before they
	// recorded the time the reminder was due.
	legacy map[int64][]time.Time
}

func (sr *sentReminders) has(taskID int64, due time.Time) bool {
	if _, sent := sr.firings[reminderFiring{taskID: taskID, due: due.Unix()}]; sent {
		return true
	}
	for _, at := range sr.legacy[taskID] {
		// Those were only ever sent in the minute before they were due.
		if at.Sub(due).Abs() <= 2*time.Minute {
			return true
		}
	}
	return false
}

// getSentReminders returns the reminders a user was notified about since the given time.
func getSentReminders(s *xorm.Session, userID int64, since time.Time) (*sentReminders, error) {
	rows := []*notifications.DatabaseNotification{}
	err := s.
		Where("notifiable_id = ? AND name = ? AND created >= ?", userID, (&ReminderDueNotification{}).Name(), since).
		Find(&rows)
	if err != nil {
		return nil, err
	}

	sent := &sentReminders{
		firings: make(map[reminderFiring]struct{}, len(rows)),
		legacy:  make(map[int64][]time.Time),
	}
	for _, row := range rows {
		payload, err := json.Marshal(row.Notification)
		if err != nil {
			return nil, err
		}
		var stored struct {
			Task struct {
				ID int64 `json:"id"`
			} `json:"task"`
		}
		if err := json.Unmarshal(payload, &stored); err != nil {
			return nil, err
		}
		if row.SubjectID == 0 {
			sent.legacy[stored.Task.ID] = append(sent.legacy[stored.Task.ID], row.Created)
			continue
		}
		sent.firings[reminderFiring{taskID: stored.Task.ID, due: row.SubjectID}] = struct{}{}
	}
	return sent, nil
}

func getTasksWithRemindersDueAndTheirUsers(s *xorm.Session, now time.Time) (reminderNotifications []*ReminderDueNotification, err error) {
	now = utils.GetTimeWithoutNanoSeconds(now)
	reminderNotifications = []*ReminderDueNotification{}

	nextMinute := now.Add(1 * time.Minute)

	log.Debugf("[Task Reminder Cron] Looking for reminders between %s and %s to send...", now.Add(-ReminderCatchUpWindow), nextMinute)

	reminders := []*TaskReminder{}
	err = s.
		Join("INNER", "tasks", "tasks.id = task_reminders.task_id").
		// All reminders from -12h to +14h to include all time zones
		Where("reminder >= ? and reminder < ?", now.Add(time.Hour*-12).Format(dbTimeFormat), nextMinute.Add(time.Hour*14).Format(dbTimeFormat)).
		And("tasks.done = false").
		And("tasks.deleted_at IS NULL").
		Find(&reminders)
	if err != nil {
		return
	}

	log.Debugf("[Task Reminder Cron] Found %d reminders", len(reminders))

	if len(reminders) == 0 {
		return
	}

	var taskIDs []int64
	for _, r := range reminders {
		taskIDs = append(taskIDs, r.TaskID)
	}

	if len(taskIDs) == 0 {
		return
	}

	usersWithReminders, err := getTaskUsersForTasks(s, taskIDs, nil)
	if err != nil {
		return
	}

	usersPerTask := make(map[int64][]*taskUser, len(usersWithReminders))
	for _, ur := range usersWithReminders {
		usersPerTask[ur.Task.ID] = append(usersPerTask[ur.Task.ID], ur)
	}

	// Reminders already sent to each user inside the catch-up window, loaded
	// once per user and run.
	sentPerUser := make(map[int64]*sentReminders)

	projects, err := GetProjectsMapSimpleByTaskIDs(s, taskIDs)
	if err != nil {
		return
	}

	// Time zone cache per time zone string to avoid parsing the same time zone over and over again
	tzs := make(map[string]*time.Location)
	// Figure out which reminders are actually due in the time zone of the users
	for _, r := range reminders {

		for _, u := range usersPerTask[r.TaskID] {

			if u.User.Timezone == "" {
				u.User.Timezone = config.GetTimeZone().String()
			}

			tz, exists := tzs[u.User.Timezone]
			if !exists {
				tz, err = time.LoadLocation(u.User.Timezone)
				if err != nil {
					return
				}
				tzs[u.User.Timezone] = tz
			}

			actualReminder := r.Reminder.In(tz)
			if !isReminderDue(actualReminder, now) {
				continue
			}

			// Set for a time that had already passed: nothing was missed.
			if actualReminder.Before(now) && r.Created.After(r.Reminder) {
				continue
			}

			sent, hasSent := sentPerUser[u.User.ID]
			if !hasSent {
				// A reminder is sent up to a minute before it is due.
				sent, err = getSentReminders(s, u.User.ID, now.Add(-ReminderCatchUpWindow-2*time.Minute))
				if err != nil {
					return
				}
				sentPerUser[u.User.ID] = sent
			}

			if sent.has(r.TaskID, r.Reminder) {
				continue
			}

			if actualReminder.Before(now) {
				log.Debugf("[Task Reminder Cron] Catching up reminder %d of task %d for user %d, due %s", r.ID, r.TaskID, u.User.ID, r.Reminder)
			}

			project := projects[u.Task.ProjectID]
			u.Task.setIdentifier(project)

			reminderNotifications = append(reminderNotifications, &ReminderDueNotification{
				User:         u.User,
				Task:         u.Task,
				Project:      project,
				TaskReminder: r,
			})
		}
	}

	return
}

// maxReminderMailsPerDay caps how many reminder mails a user gets per day
// (from midnight in their time zone), like TickTick. Reminders past the cap
// still show up in the app.
const maxReminderMailsPerDay = 50

// countRemindersToday counts the reminder notifications the user got since
// midnight in their time zone. Every reminder is stored in-app, so for a user
// with email reminders on this is the number of reminder mails sent today.
func countRemindersToday(s *xorm.Session, u *user.User, now time.Time) (int64, error) {
	tz := config.GetTimeZone()
	if u.Timezone != "" {
		loc, err := time.LoadLocation(u.Timezone)
		if err != nil {
			return 0, err
		}
		tz = loc
	}
	local := now.In(tz)
	midnight := time.Date(local.Year(), local.Month(), local.Day(), 0, 0, 0, 0, tz)

	return s.
		Where("notifiable_id = ? AND name = ? AND created >= ?", u.ID, (&ReminderDueNotification{}).Name(), midnight).
		Count(&notifications.DatabaseNotification{})
}

// The in-app notification is always stored; ReminderDueNotification.ToMail decides about mail.
func sendDueReminders(s *xorm.Session, now time.Time, webhookEnabled bool) error {
	reminders, err := getTasksWithRemindersDueAndTheirUsers(s, now)
	if err != nil {
		return fmt.Errorf("could not get tasks with reminders in the next minute: %w", err)
	}

	if len(reminders) == 0 {
		return nil
	}

	log.Debugf("[Task Reminder Cron] Sending %d reminders", len(reminders))

	// Reminders sent today per user, including the ones from this run.
	sentToday := make(map[int64]int64)

	for _, n := range reminders {
		if n.User.EmailRemindersEnabled {
			count, counted := sentToday[n.User.ID]
			if !counted {
				count, err = countRemindersToday(s, n.User, now)
				if err != nil {
					return fmt.Errorf("could not count today's reminders of user %d: %w", n.User.ID, err)
				}
			}
			n.mailLimitReached = count >= maxReminderMailsPerDay
			sentToday[n.User.ID] = count + 1
		}

		err = notifications.Notify(n.User, n, s)
		if err != nil {
			return fmt.Errorf("could not notify user %d: %w", n.User.ID, err)
		}

		if webhookEnabled {
			err = events.Dispatch(&TaskReminderFiredEvent{
				Task:     n.Task,
				User:     n.User,
				Project:  n.Project,
				Reminder: n.TaskReminder,
			})
			if err != nil {
				log.Errorf("[Task Reminder Cron] Could not dispatch reminder event for task %d: %s", n.Task.ID, err)
			}
		}

		log.Debugf("[Task Reminder Cron] Sent reminder for task %d to user %d", n.Task.ID, n.User.ID)
	}

	return nil
}

// RegisterReminderCron registers a cron function which runs every minute to check if any reminders are due the
// next minute to send notifications.
func RegisterReminderCron() {
	webhookEnabled := config.WebhooksEnabled.GetBool()

	if !config.ServiceEnableEmailReminders.GetBool() || !config.MailerEnabled.GetBool() {
		log.Info("Mailer is disabled, not sending reminders per mail")
	}

	tz := config.GetTimeZone()
	log.Debugf("[Task Reminder Cron] Timezone is %s", tz)

	err := cron.Schedule("* * * * *", func() {
		s := db.NewSession()
		defer s.Close()

		if err := sendDueReminders(s, time.Now(), webhookEnabled); err != nil {
			log.Errorf("[Task Reminder Cron] %s", err)
			_ = s.Rollback()
			return
		}

		if err := s.Commit(); err != nil {
			log.Errorf("[Task Reminder Cron] Could not commit: %s", err)
		}
	})
	if err != nil {
		log.Fatalf("Could not register reminder cron: %s", err)
	}
}
