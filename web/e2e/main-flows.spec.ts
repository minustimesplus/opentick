import {expect, test, type Page} from '@playwright/test'

const row = (page: Page, title: string) => page.locator('[data-task-id]').filter({hasText: title})

/** Stands in for the desktop app; `wishAnswer` is the summary of a Gemini plan. */
async function fakeDesktop(page: Page, options: {hasKey: boolean, wishAnswer?: string}) {
	await page.addInitScript(({hasKey, wishAnswer}) => {
		Object.assign(window, {
			ttDesktop: {
				getServerUrl: async () => '',
				onUpdateReady: () => {},
				gemini: {
					status: async () => ({
						hasKey,
						persistent: true,
					}),
					generate: async ({messages}: {messages: {text: string}[]}) => {
						const last = messages.at(-1)!.text
						if (!last.startsWith('{')) {
							return {
								text: JSON.stringify({
									reply: `Asked the AI: ${last}`,
									changes: [],
								}),
							}
						}
						const {wish, tasks} = JSON.parse(last)
						return {
							text: JSON.stringify({
								summary: `${wishAnswer} (${wish})`,
								blocks: [{
									taskId: tasks.at(-1).id,
									start: '15:00',
									minutes: 45,
									reason: 'As you asked',
								}],
							}),
						}
					},
				},
			},
		})
	}, options)
}

async function ask(page: Page, text: string) {
	await page.getByPlaceholder('Ask about your tasks').fill(text)
	await page.keyboard.press('Enter')
}

async function addTask(page: Page, text: string) {
	const input = page.locator('.qa input')
	// The space ends the last word, so Enter doesn't take a suggestion for it.
	await input.fill(`${text} `)
	await input.press('Enter')
}

test.beforeEach(async ({page}) => {
	await page.goto('/')
	await page.getByRole('button', {name: 'Use without an account'}).click()
	await page.goto('/tasks/today')
	await expect(page.locator('.qa input')).toBeVisible()
})

test('adds a task with a date and priority, and keeps it after a reload', async ({page}) => {
	await addTask(page, 'Buy flowers today 5pm !high')
	await expect(row(page, 'Buy flowers')).toBeVisible()
	await page.reload()
	await expect(row(page, 'Buy flowers')).toBeVisible()
	await expect(row(page, 'Buy flowers')).not.toContainText('!high')
})

test('completes a task and undoes it', async ({page}) => {
	await addTask(page, 'Return library books today')
	const task = row(page, 'Return library books')
	await task.getByRole('checkbox').click()
	await expect(task).toHaveCount(0)
	await page.locator('body').press('Control+z')
	await expect(task).toBeVisible()
})

test('edits a title in the detail pane', async ({page}) => {
	await addTask(page, 'Call the plumber today')
	await row(page, 'Call the plumber').click()
	const title = page.locator('.detail textarea, .detail input').first()
	await title.fill('Call the electrician')
	await title.blur()
	await expect(row(page, 'Call the electrician')).toBeVisible()
})

test('opens every view without errors', async ({page}) => {
	const errors: string[] = []
	page.on('pageerror', e => errors.push(e.message))
	for (const path of ['/matrix', '/calendar', '/habits', '/focus', '/countdowns', '/statistics', '/tasks/week']) {
		await page.goto(path)
		await expect(page).toHaveURL(new RegExp(`${path}`))
		await expect(page.locator('main'), path).toContainText(/\w/)
	}
	await page.goto('/search')
	await expect(page.locator('main input').first()).toBeVisible()
	expect(errors).toEqual([])
})

test('settings open and every section shows', async ({page}) => {
	await page.locator('body').press('g')
	await page.locator('body').press('s')
	const dialog = page.getByRole('dialog', {name: 'Settings'})
	await expect(dialog).toBeVisible()
	for (const item of await dialog.locator('.nav-item').all()) {
		await item.click()
		await expect(dialog.locator('.panel')).not.toBeEmpty()
	}
	await expect(dialog.getByText('Coming soon')).toHaveCount(0)
})

test('finds a Gemini model by scrolling and by searching', async ({page}) => {
	await page.addInitScript(() => {
		const models = Array.from({length: 60}, (_, i) => ({
			id: `gemini-test-${i}`,
			name: `Test model ${i}`,
		}))
		models.push({
			id: 'gemini-4-neon',
			name: 'Gemini Neon',
		})
		Object.assign(window, {
			ttDesktop: {
				getServerUrl: async () => '',
				onUpdateReady: () => {},
				gemini: {
					status: async () => ({
						hasKey: true,
						persistent: true,
					}),
					models: async () => ({models}),
				},
			},
		})
	})
	await page.reload()
	await expect(page.locator('.qa input')).toBeVisible()
	await page.locator('body').press('g')
	await page.locator('body').press('s')
	const dialog = page.getByRole('dialog', {name: 'Settings'})
	await dialog.locator('.nav-item').filter({hasText: 'AI Features'}).click()
	const picker = dialog.locator('.s-row').filter({hasText: 'Model'}).getByRole('button')
	await picker.click()

	const menu = page.locator('.popover')
	const neon = menu.getByRole('button', {name: 'Gemini Neon'})
	await expect(neon).not.toBeInViewport()
	await menu.getByRole('button', {name: 'Test model 0', exact: true}).hover()
	await page.mouse.wheel(0, 5000)
	await expect(neon).toBeInViewport()

	const search = menu.getByPlaceholder('Search')
	await search.fill('no such model')
	await expect(menu).toContainText('No results')
	await search.fill('gemini 4 neon')
	await expect(menu.locator('.menu-item')).toHaveCount(1)
	await neon.click()
	await expect(picker).toHaveText('Gemini Neon')
})

test('edits and completes the tasks an AI answer mentions', async ({page}) => {
	await addTask(page, 'Feed the neighbor cat today')
	await addTask(page, 'Pay the rent today')
	await expect(row(page, 'Pay the rent')).toBeVisible()
	await page.addInitScript(() => {
		Object.assign(window, {
			ttDesktop: {
				getServerUrl: async () => '',
				onUpdateReady: () => {},
				gemini: {
					status: async () => ({
						hasKey: true,
						persistent: true,
					}),
					generate: async ({system}: {system: string}) => {
						const {openTasks} = JSON.parse(system.split('\n').at(-1)!)
						const mark = (title: string) => {
							const task = openTasks.find((x: {title: string}) => x.title === title)
							return `[[${task.id}|${task.title}]]`
						}
						const cat = mark('Feed the neighbor cat')
						return {
							text: JSON.stringify({
								reply: `Start with ${cat}, it is quick.\n\nDue today:\n${cat}\n${mark('Pay the rent')}`,
								changes: [{
									type: 'create',
									title: 'Buy cat food',
								}],
							}),
						}
					},
				},
			},
		})
	})
	await page.goto('/chat')
	await page.getByPlaceholder('Ask about your tasks').fill('What is due today?')
	await page.keyboard.press('Enter')

	const answer = page.locator('.msg.model')
	const cat = answer.locator('[data-task-id]').filter({hasText: 'Feed the neighbor cat'})
	await expect(cat).toHaveCount(2)
	await expect(answer).not.toContainText('[[')

	await answer.locator('.tasks [data-task-id]').filter({hasText: 'Pay the rent'}).click()
	const title = page.locator('.drawer textarea, .drawer input').first()
	await title.fill('Pay the new rent')
	await title.blur()
	await page.keyboard.press('Escape')
	await expect(page.locator('.drawer')).toHaveCount(0)
	await expect(answer).toContainText('Pay the new rent')

	await cat.first().getByRole('checkbox').click()
	for (const mention of await cat.all()) {
		await expect(mention.getByRole('checkbox')).toHaveAttribute('aria-checked', 'true')
	}

	await cat.last().click({button: 'right'})
	await expect(page.locator('.menu, .ctx').first()).toBeVisible()
	await page.keyboard.press('Escape')

	await answer.getByRole('button', {name: 'Apply changes'}).click()
	await answer.getByRole('button', {name: 'Buy cat food'}).click()
	await expect(page.locator('.drawer')).toBeVisible()
})

for (const size of [
	{
		name: 'desktop',
		width: 1280,
		height: 500,
	},
	{
		name: 'phone',
		width: 390,
		height: 700,
	},
]) {
	test(`opens the planner from the calendar on a ${size.name}`, async ({page}) => {
		await page.setViewportSize(size)
		await page.goto('/calendar')
		const button = page.getByRole('link', {name: 'Plan my day'})
		const sidebar = page.locator('.cal-side')
		const toggle = page.locator('.cal-main .head .icon-btn').first()
		await expect(button).toBeVisible()
		const view = (await page.locator('.cal-view').boundingBox())!
		const box = (await button.boundingBox())!
		expect(view.x + view.width - box.x - box.width).toBeLessThan(30)
		expect(view.y + view.height - box.y - box.height).toBeLessThan(30)

		const wasOpen = await sidebar.isVisible()
		await toggle.click()
		await expect(sidebar).toHaveCount(wasOpen ? 0 : 1)
		await expect(button).toBeVisible()
		if (size.name === 'phone') {
			await page.locator('.sheet-backdrop').click({
				position: {
					x: 370,
					y: 100,
				},
			})
			await expect(sidebar).toHaveCount(0)
		} else {
			// At the end of the arrange panel, the last row stays above the button.
			await button.click({trial: true})
			await page.getByRole('button', {name: 'Arrange tasks'}).click()
			await page.locator('.ar-list').evaluate(el => el.scrollTo({top: el.scrollHeight}))
			const last = (await page.locator('.ar-row').last().boundingBox())!
			expect(last.y + last.height).toBeLessThanOrEqual(box.y)
			await page.getByRole('button', {name: 'Arrange tasks'}).click()
		}

		// The hour grid scrolls clear of it too, and the tab bar stays below.
		const grid = page.locator('.tg-body')
		await grid.evaluate(el => el.scrollTo({top: el.scrollHeight}))
		const content = (await page.locator('.tg-inner').boundingBox())!
		expect(content.y + content.height).toBeLessThanOrEqual(box.y)
		if (size.name === 'phone') {
			const rail = (await page.locator('.rail').boundingBox())!
			expect(box.y + box.height).toBeLessThanOrEqual(rail.y)
		}

		await button.click()
		await expect(page).toHaveURL(/\/plan$/)
		await expect(page.getByRole('heading', {name: 'Plan my day'})).toBeVisible()
		// Without the desktop app there is neither Gemini nor a chat to offer.
		await expect(page.locator('main')).not.toContainText('Gemini')
		await expect(page.getByRole('button', {name: 'Chat'})).toHaveCount(0)
	})
}

test('hides the planner when AI is turned off', async ({page}) => {
	await page.goto('/calendar')
	await expect(page.getByRole('link', {name: 'Plan my day'})).toBeVisible()
	await page.locator('body').press('g')
	await page.locator('body').press('s')
	const dialog = page.getByRole('dialog', {name: 'Settings'})
	await dialog.getByRole('button', {name: 'Features', exact: true}).click()
	await dialog.locator('.feature').filter({has: page.getByText('AI', {exact: true})}).getByRole('switch').click()
	await page.keyboard.press('Escape')
	await expect(page.getByRole('link', {name: 'Plan my day'})).toHaveCount(0)
	await page.goto('/plan')
	await expect(page).toHaveURL(/\/tasks\/today/)
})

test('plans the day from the chat without a Gemini key', async ({page}) => {
	await addTask(page, 'Write the report tomorrow !high')
	await addTask(page, 'Water the plants tomorrow')
	await fakeDesktop(page, {hasKey: false})
	await page.goto('/calendar')
	await page.getByRole('link', {name: 'Chat'}).click()
	await expect(page).toHaveURL(/\/chat$/)

	await ask(page, 'Plan tomorrow, gym at 6')
	const card = page.locator('.plan-card')
	await expect(card).toContainText('Tomorrow')
	const report = card.locator('li').filter({hasText: 'Write the report'})
	await expect(report).toContainText(/\d:\d\d/)
	await expect(card.locator('li').filter({hasText: 'Water the plants'})).toContainText(/\d:\d\d/)
	await expect(card).toContainText('was not used')

	// Changes in the planner show on the card.
	await card.getByRole('button', {name: 'Open planner'}).click()
	await expect(page.getByRole('button', {name: 'Tomorrow'})).toHaveAttribute('aria-pressed', 'true')
	await page.locator('.block').filter({hasText: 'Water the plants'}).hover()
	await page.locator('.block').filter({hasText: 'Water the plants'}).getByRole('button', {name: 'Take out of the plan'}).click()
	await page.getByRole('button', {name: 'Chat'}).click()
	await expect(card).toContainText('Not in the plan')

	await card.getByRole('button', {name: 'Accept plan'}).click()
	await expect(card).toContainText('Applied')
	await expect(card.getByRole('button', {name: 'Accept plan'})).toHaveCount(0)
	await expect(report).toContainText(/\d:\d\d/)
	await expect(page.getByText('tasks scheduled')).toBeVisible()
	await page.goto('/plan')
	await page.getByRole('button', {name: 'Tomorrow'}).click()
	// With a time of its own the report is a fixed entry now, and the other task still needs one.
	await expect(page.locator('.busy').filter({hasText: 'Write the report'})).toBeVisible()
	await expect(page.locator('.block').filter({hasText: 'Water the plants'})).toBeVisible()
})

test('gives the wish to Gemini and leaves questions to the chat', async ({page}) => {
	await addTask(page, 'Write the report tomorrow !high')
	await addTask(page, 'Go to the gym tomorrow')
	await fakeDesktop(page, {
		hasKey: true,
		wishAnswer: 'Gym in the afternoon',
	})
	await page.goto('/chat')

	await ask(page, 'plan tomorrow, gym at 3')
	const card = page.locator('.plan-card')
	await expect(card).toContainText('Gym in the afternoon (gym at 3)')
	await expect(card.locator('li').first()).toContainText('Go to the gym')
	await expect(card).not.toContainText('not used')
	await expect(card).not.toContainText('could not')

	await ask(page, 'How do I plan my day better?')
	await expect(page.locator('.msg.model').last()).toContainText('Asked the AI: How do I plan my day better?')
	await expect(card).toHaveCount(1)
})
