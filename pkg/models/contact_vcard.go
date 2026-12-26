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
	"bytes"
	"encoding/base64"
	"io"
	"mime/quotedprintable"
	"regexp"
	"strings"
	"time"
	"unicode/utf8"

	"code.vikunja.io/api/pkg/web"

	"xorm.io/xorm"
)

// vcardProperty is one unfolded content line of a vCard.
type vcardProperty struct {
	name   string
	params map[string][]string
	value  string
}

func (p *vcardProperty) hasType(t string) bool {
	for _, v := range p.params["TYPE"] {
		if strings.EqualFold(v, t) {
			return true
		}
	}
	return false
}

// isPreferred is TYPE=PREF in vCard 2.1 and 3, and PREF=1 in vCard 4.
func (p *vcardProperty) isPreferred() bool {
	return p.hasType("PREF") || len(p.params["PREF"]) > 0
}

// vcardItem is a person read from a vCard.
type vcardItem struct {
	contact    Contact
	note       string
	categories []string
	photo      []byte
}

var vcardLineFold = regexp.MustCompile("\r?\n[ \t]")

// splitVcard splits at sep where it is not escaped with a backslash or inside quotes.
func splitVcard(text string, sep rune, quotes bool) []string {
	parts := []string{}
	var cur strings.Builder
	escaped, quoted := false, false
	for _, ch := range text {
		switch {
		case escaped:
			escaped = false
		case ch == '\\':
			escaped = true
		case quotes && ch == '"':
			quoted = !quoted
		case ch == sep && !quoted:
			parts = append(parts, cur.String())
			cur.Reset()
			continue
		}
		cur.WriteRune(ch)
	}
	return append(parts, cur.String())
}

func unescapeVcard(text string) string {
	var out strings.Builder
	escaped := false
	for _, ch := range text {
		if !escaped {
			if ch == '\\' {
				escaped = true
			} else {
				out.WriteRune(ch)
			}
			continue
		}
		escaped = false
		if ch == 'n' || ch == 'N' {
			ch = '\n'
		}
		out.WriteRune(ch)
	}
	return strings.TrimSpace(out.String())
}

// vcardComponents splits a structured value like N, ORG or ADR.
func vcardComponents(value string) []string {
	parts := splitVcard(value, ';', false)
	for i, p := range parts {
		parts[i] = unescapeVcard(p)
	}
	return parts
}

func parseVcardLine(line string) *vcardProperty {
	head := splitVcard(line, ':', true)[0]
	if len(head) == len(line) {
		return nil
	}
	parts := splitVcard(head, ';', true)
	name := strings.ToUpper(parts[0])
	// Apple groups properties: item1.EMAIL
	if i := strings.LastIndex(name, "."); i >= 0 {
		name = name[i+1:]
	}
	p := &vcardProperty{
		name:   strings.TrimSpace(name),
		params: map[string][]string{},
		value:  line[len(head)+1:],
	}
	for _, param := range parts[1:] {
		key, value, found := strings.Cut(param, "=")
		if !found {
			// vCard 2.1 writes bare types: TEL;CELL
			key, value = "TYPE", param
			if strings.EqualFold(param, "QUOTED-PRINTABLE") || strings.EqualFold(param, "BASE64") {
				key = "ENCODING"
			}
		}
		key = strings.ToUpper(strings.TrimSpace(key))
		for _, v := range strings.Split(strings.Trim(value, `"`), ",") {
			p.params[key] = append(p.params[key], strings.TrimSpace(v))
		}
	}
	return p
}

func (p *vcardProperty) isEncoding(names ...string) bool {
	for _, e := range p.params["ENCODING"] {
		for _, n := range names {
			if strings.EqualFold(e, n) {
				return true
			}
		}
	}
	return false
}

func parseVcardProperties(text string) []*vcardProperty {
	text = vcardLineFold.ReplaceAllString(strings.TrimPrefix(text, "\uFEFF"), "")
	lines := strings.Split(strings.ReplaceAll(text, "\r\n", "\n"), "\n")
	props := []*vcardProperty{}
	for i := 0; i < len(lines); i++ {
		p := parseVcardLine(lines[i])
		if p == nil {
			continue
		}
		if p.isEncoding("QUOTED-PRINTABLE") {
			// Quoted-printable continues a line with a trailing "=" instead of folding it.
			for strings.HasSuffix(p.value, "=") && i+1 < len(lines) {
				i++
				p.value = strings.TrimSuffix(p.value, "=") + lines[i]
			}
			if decoded, err := io.ReadAll(quotedprintable.NewReader(strings.NewReader(p.value))); err == nil {
				p.value = string(decoded)
			}
		}
		p.value = strings.ToValidUTF8(p.value, "")
		props = append(props, p)
	}
	return props
}

func (p *vcardProperty) photoBytes() []byte {
	data := p.value
	if _, after, found := strings.Cut(data, ";base64,"); found && strings.HasPrefix(data, "data:") {
		data = after
	} else if !p.isEncoding("B", "BASE64") {
		// A photo URL. Fetching it would let a vCard make the server send requests.
		return nil
	}
	photo, err := base64.StdEncoding.DecodeString(strings.Join(strings.Fields(data), ""))
	if err != nil || len(photo) > MaxContactPhotoBytes {
		return nil
	}
	return photo
}

func (p *vcardProperty) birthday() string {
	v, _, _ := strings.Cut(strings.TrimSpace(p.value), "T")
	digits := strings.ReplaceAll(v, "-", "")
	switch {
	case strings.HasPrefix(v, "--") && len(digits) == 4:
		v = digits[:2] + "-" + digits[2:]
	case len(digits) == 8:
		v = digits[:4] + "-" + digits[4:6] + "-" + digits[6:]
	}
	b := NormalizeBirthday(v)
	// Apple writes birthdays without a year with a placeholder year.
	if omit := p.params["X-APPLE-OMIT-YEAR"]; len(omit) > 0 && strings.HasPrefix(b, omit[0]+"-") {
		b = strings.TrimPrefix(b, omit[0]+"-")
	}
	return b
}

// Address books add these to every contact.
var vcardSystemCategories = map[string]bool{
	"mycontacts": true,
	"starred":    true,
}

func cutRunes(text string, limit int) string {
	if utf8.RuneCountInString(text) <= limit {
		return text
	}
	return string([]rune(text)[:limit])
}

// vcardCollector gathers what a card may repeat: the preferred value becomes
// the contact's, the others are kept in the note.
type vcardCollector struct {
	values []string
	pref   int
}

func (v *vcardCollector) add(p *vcardProperty, value string) {
	if value == "" {
		return
	}
	if p.isPreferred() && v.pref < 0 {
		v.pref = len(v.values)
	}
	v.values = append(v.values, value)
}

func (v *vcardCollector) split() (first string, rest []string) {
	if len(v.values) == 0 {
		return "", nil
	}
	i := max(v.pref, 0)
	rest = append(rest, v.values[:i]...)
	return v.values[i], append(rest, v.values[i+1:]...)
}

func vcardLocation(value string) string {
	c := vcardComponents(value)
	place := []string{}
	// Post box, extended address, street, city, region, postal code, country.
	for _, i := range []int{3, 4, 6} {
		if i < len(c) && c[i] != "" {
			place = append(place, c[i])
		}
	}
	return strings.Join(place, ", ")
}

func vcardItemFrom(props []*vcardProperty) *vcardItem {
	item := &vcardItem{}
	c := &item.contact
	emails, phones := &vcardCollector{pref: -1}, &vcardCollector{pref: -1}
	structured := ""
	notes := []string{}
	for _, p := range props {
		text := unescapeVcard(p.value)
		switch p.name {
		case "FN":
			c.FullName = text
		case "N":
			n := append(vcardComponents(p.value), "", "", "")
			structured = strings.Join(strings.Fields(n[1]+" "+n[2]+" "+n[0]), " ")
		case "ORG":
			c.Company = vcardComponents(p.value)[0]
		case "TITLE":
			c.Title = text
		case "EMAIL":
			emails.add(p, strings.TrimPrefix(text, "mailto:"))
		case "TEL":
			phones.add(p, strings.TrimPrefix(text, "tel:"))
		case "ADR":
			if loc := vcardLocation(p.value); loc != "" && (c.Location == "" || p.isPreferred()) {
				c.Location = loc
			}
		case "URL", "X-SOCIALPROFILE":
			if strings.Contains(strings.ToLower(text), "linkedin.com/in/") {
				c.LinkedinURL = text
			}
		case "BDAY":
			c.Birthday = p.birthday()
		case "NOTE":
			if text != "" {
				notes = append(notes, text)
			}
		case "CATEGORIES":
			for _, cat := range splitVcard(p.value, ',', false) {
				if cat = unescapeVcard(cat); cat != "" && !vcardSystemCategories[FoldContactText(cat)] {
					item.categories = append(item.categories, cutRunes(cat, 250))
				}
			}
		case "PHOTO":
			item.photo = p.photoBytes()
		}
	}
	if c.FullName == "" {
		c.FullName = structured
	}
	var more []string
	c.Email, more = emails.split()
	c.Phone, notes = firstPhone(phones, append(notes, more...))
	item.note = strings.Join(notes, "\n")
	for name, limit := range map[string]int{
		"full_name":    250,
		"company":      250,
		"title":        250,
		"location":     250,
		"email":        250,
		"phone":        100,
		"linkedin_url": 250,
	} {
		f := c.editableField(name)
		*f = cutRunes(*f, limit)
	}
	return item
}

func firstPhone(phones *vcardCollector, notes []string) (string, []string) {
	phone, more := phones.split()
	return phone, append(notes, more...)
}

func parseVcards(text string) []*vcardItem {
	items := []*vcardItem{}
	var card []*vcardProperty
	open := false
	for _, p := range parseVcardProperties(text) {
		switch {
		case p.name == "BEGIN" && strings.EqualFold(strings.TrimSpace(p.value), "VCARD"):
			open = true
			card = nil
		case p.name == "END" && strings.EqualFold(strings.TrimSpace(p.value), "VCARD") && open:
			items = append(items, vcardItemFrom(card))
			open = false
		case open:
			card = append(card, p)
		}
	}
	return items
}

// contactMatcher finds the contact an imported person already is.
type contactMatcher struct {
	byLinkedin map[string]*Contact
	byEmail    map[string]*Contact
	byName     map[string]*Contact
}

func phoneDigits(phone string) string {
	return strings.Join(digitRun.FindAllString(phone, -1), "")
}

// nameKey identifies people without an email or LinkedIn URL, so importing
// the same address book twice does not double them.
func (c *Contact) nameKey() string {
	return FoldContactText(c.FullName) + "|" + phoneDigits(c.Phone)
}

func (m *contactMatcher) add(c *Contact) {
	if u := NormalizeLinkedinURL(c.LinkedinURL); u != "" {
		m.byLinkedin[u] = c
	}
	if e := strings.ToLower(strings.TrimSpace(c.Email)); e != "" {
		m.byEmail[e] = c
	}
	m.byName[c.nameKey()] = c
}

func (m *contactMatcher) find(c *Contact) *Contact {
	if found := m.byLinkedin[c.LinkedinURL]; found != nil {
		return found
	}
	if found := m.byEmail[strings.ToLower(c.Email)]; found != nil {
		return found
	}
	// A shared name alone does not make two people with different emails one.
	if found := m.byName[c.nameKey()]; found != nil && (c.Email == "" || found.Email == "") {
		return found
	}
	return nil
}

// ImportVcards merges the people of a vCard file into the user's contacts.
// Known people only get their empty fields filled: address books are often
// older than what is already there.
func ImportVcards(s *xorm.Session, a web.Auth, text string) (*ContactImportResult, error) {
	if _, isShareAuth := a.(*LinkSharing); isShareAuth {
		return nil, ErrGenericForbidden{}
	}
	items := parseVcards(text)
	if len(items) == 0 {
		return nil, ErrContactImportEmpty{}
	}
	userID := a.GetID()
	existing := []*Contact{}
	if err := s.Omit("raw_data").Where("user_id = ?", userID).Find(&existing); err != nil {
		return nil, err
	}
	m := &contactMatcher{
		byLinkedin: map[string]*Contact{},
		byEmail:    map[string]*Contact{},
		byName:     map[string]*Contact{},
	}
	for _, c := range existing {
		m.add(c)
	}
	tags, err := listContactTags(s, userID)
	if err != nil {
		return nil, err
	}
	b := &bundleImporter{
		s:      s,
		userID: userID,
		tags:   tags,
	}

	res := &ContactImportResult{}
	for _, item := range items {
		incoming := &item.contact
		if err := incoming.normalize(); err != nil {
			return nil, err
		}
		if incoming.FullName == "" && incoming.LinkedinURL == "" && incoming.Email == "" {
			res.Skipped++
			continue
		}
		c := m.find(incoming)
		if c == nil {
			c = incoming
			c.UserID = userID
			c.Source = ContactSourceVcard
			c.LockedFields = []string{}
			c.FirstName, c.LastName = splitContactName(c.FullName)
			if _, err := s.Insert(c); err != nil {
				return nil, err
			}
			res.Created++
		} else {
			if err := c.fillFrom(s, incoming); err != nil {
				return nil, err
			}
			res.Updated++
		}
		m.add(c)
		if err := b.writeVcardExtras(a, c, item); err != nil {
			return nil, err
		}
	}
	return res, nil
}

// fillFrom writes the fields of incoming that c has no value for.
func (c *Contact) fillFrom(s *xorm.Session, incoming *Contact) error {
	cols := []string{}
	for _, name := range contactEditableFields {
		field := c.editableField(name)
		value := *incoming.editableField(name)
		// An empty locked field was cleared by hand.
		if value == "" || *field != "" || c.isLocked(name) {
			continue
		}
		*field = value
		cols = append(cols, name)
		if name == "full_name" {
			c.FirstName, c.LastName = splitContactName(value)
			cols = append(cols, "first_name", "last_name")
		}
	}
	if len(cols) == 0 {
		return nil
	}
	_, err := s.ID(c.ID).Cols(cols...).Update(c)
	return err
}

// writeVcardExtras adds the note, tags and photo of a card, unless the contact has them.
func (b *bundleImporter) writeVcardExtras(a web.Auth, c *Contact, item *vcardItem) error {
	if item.note != "" {
		stored := &Contact{ID: c.ID}
		if err := stored.load(b.s); err != nil {
			return err
		}
		if err := stored.loadRelations(b.s); err != nil {
			return err
		}
		// Our own export joins everything into one note.
		known := stored.vcardNote() == item.note
		for _, n := range stored.Notes {
			known = known || n.Body == item.note
		}
		if !known {
			if err := c.AddNote(b.s, &ContactNote{Body: item.note}); err != nil {
				return err
			}
		}
	}
	for _, name := range item.categories {
		id, err := b.tagID(name)
		if err != nil {
			return err
		}
		link := &ContactTagLink{
			ContactID: c.ID,
			TagID:     id,
		}
		has, err := b.s.Where("contact_id = ? AND tag_id = ?", c.ID, id).Exist(&ContactTagLink{})
		if err != nil {
			return err
		}
		if has {
			continue
		}
		if _, err := b.s.Insert(link); err != nil {
			return err
		}
	}
	if item.photo == nil || c.ImageFileID != 0 || c.isLocked(ContactLockPhoto) {
		return nil
	}
	// One broken picture must not fail the whole address book.
	if err := c.SetPhoto(b.s, a, bytes.NewReader(item.photo), false); err != nil && !IsErrContactPhotoInvalid(err) {
		return err
	}
	return nil
}

var vcardEscaper = strings.NewReplacer(`\`, `\\`, ";", `\;`, ",", `\,`, "\r\n", `\n`, "\n", `\n`, "\r", "")

// writeVcardLine folds at 75 bytes, never inside a character, as RFC 6350 asks.
func writeVcardLine(out *strings.Builder, line string) {
	width := 0
	for _, ch := range line {
		n := utf8.RuneLen(ch)
		if width+n > 75 {
			out.WriteString("\r\n ")
			width = 1
		}
		out.WriteRune(ch)
		width += n
	}
	out.WriteString("\r\n")
}

// vcardNote is everything written about the contact, as a card has room for one note.
func (c *Contact) vcardNote() string {
	notes := []string{}
	if about := strings.TrimSpace(c.About); about != "" {
		notes = append(notes, about)
	}
	for _, n := range c.Notes {
		notes = append(notes, n.Body)
	}
	return strings.Join(notes, "\n\n")
}

func (c *Contact) writeVcard(out *strings.Builder) {
	prop := func(name, value string) {
		if value != "" {
			writeVcardLine(out, name+":"+vcardEscaper.Replace(value))
		}
	}
	// 3.0 is what Google Contacts, Apple Contacts and Outlook all read.
	prop("BEGIN", "VCARD")
	prop("VERSION", "3.0")
	prop("FN", c.Name)
	first, last := splitContactName(c.Name)
	writeVcardLine(out, "N:"+vcardEscaper.Replace(last)+";"+vcardEscaper.Replace(first)+";;;")
	prop("ORG", c.Company)
	prop("TITLE", c.Title)
	prop("EMAIL", c.Email)
	prop("TEL", c.Phone)
	if c.Location != "" {
		writeVcardLine(out, "ADR:;;;"+vcardEscaper.Replace(c.Location)+";;;")
	}
	if c.LinkedinURL != "" {
		writeVcardLine(out, "URL:"+c.LinkedinURL)
	}
	switch {
	case len(c.Birthday) == 5:
		// 3.0 has no way to leave out the year but Apple's, which Google reads too.
		writeVcardLine(out, "BDAY;X-APPLE-OMIT-YEAR=1604:1604-"+c.Birthday)
	case c.Birthday != "":
		writeVcardLine(out, "BDAY:"+c.Birthday)
	}
	prop("NOTE", c.vcardNote())
	if len(c.Tags) > 0 {
		tags := make([]string, 0, len(c.Tags))
		for _, t := range c.Tags {
			tags = append(tags, vcardEscaper.Replace(t))
		}
		writeVcardLine(out, "CATEGORIES:"+strings.Join(tags, ","))
	}
	writeVcardLine(out, "REV:"+c.Updated.UTC().Format(time.RFC3339))
	prop("END", "VCARD")
}

// ExportVcards returns all contacts of the user as one vCard file, without photos.
func ExportVcards(s *xorm.Session, a web.Auth) ([]byte, error) {
	if _, isShareAuth := a.(*LinkSharing); isShareAuth {
		return nil, ErrGenericForbidden{}
	}
	contacts, err := loadFullContacts(s, a.GetID(), nil)
	if err != nil {
		return nil, err
	}
	var out strings.Builder
	for _, c := range contacts {
		c.writeVcard(&out)
	}
	return []byte(out.String()), nil
}
