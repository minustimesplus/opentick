import {expect, test, type Page} from '@playwright/test'

/** What the server remembers between requests, standing in for OpenTick and its Hermes agent. */
interface Server {
	config: Record<string, unknown>
	/** Bodies of the requests to the chat. */
	sent: Record<string, unknown>[]
	decision?: boolean
	/** Whether Hermes wrote on its own. */
	unread?: boolean
	/** The lasting conversation; undefined before its first message. */
	main?: {id: number, role: 'user' | 'assistant', text: string}[]
	/** How often an answer was followed. */
	connections: number
}

const milk = {
	id: 12,
	title: 'Buy milk',
	done: false,
	project_id: 1,
	priority: 0,
}

/** Signs in to a made-up server. Without `hermes`, it offers no Hermes chat. */
async function signIn(page: Page, hermes: 'missing' | 'offered' | 'connected', main?: Server['main']): Promise<Server> {
	const server: Server = {
		main,
		config: {
			claude_fire_url: '',
			hermes_available: hermes !== 'missing',
			hermes_enabled: hermes === 'connected',
			hermes_key_set: hermes === 'connected',
			hermes_url: hermes === 'connected' ? 'http://hermes:8642' : '',
		},
		sent: [],
		connections: 0,
	}
	const events = (...list: object[]) => `: open\n\n${list.map(e => `data: ${JSON.stringify(e)}\n\n`).join('')}`

	await page.route('**/api/v2/**', async route => {
		const request = route.request()
		const path = new URL(request.url()).pathname.replace('/api/v2', '')
		const call = `${request.method()} ${path}`
		const json = (body: unknown, status = 200) => route.fulfill({
			status,
			json: body,
		})

		if (call === 'GET /user') {
			return json({
				id: 1,
				username: 'sam',
				settings: {
					default_project_id: 1,
					frontend_settings: {},
				},
			})
		}
		if (call === 'GET /projects') {
			return json({
				items: [{
					id: 1,
					title: 'Inbox',
					views: [],
				}],
				total_pages: 1,
			})
		}
		if (call === 'GET /tasks') {
			return json({
				items: (server.decision || server.main) && request.url().includes('false') ? [milk] : [],
				total_pages: 1,
			})
		}
		if (call === 'GET /agents/config') return json(server.config)
		if (call === 'PUT /agents/chat/config') {
			const body = request.postDataJSON() as {url: string, key?: string, enabled: boolean}
			if (body.key === 'wrong') {
				return json({
					detail: 'Hermes refused the API key.',
					code: 25007,
				}, 424)
			}
			server.config = {
				...server.config,
				hermes_url: body.url,
				hermes_enabled: body.enabled && !!body.url,
				hermes_key_set: !!body.url,
			}
			return json(server.config)
		}
		if (call === 'POST /agents/chat/runs') {
			server.sent.push(request.postDataJSON())
			return json({
				id: 8,
				run_id: 'run_1',
				title: 'Remind me to buy milk',
			}, 201)
		}
		if (call === 'GET /agents/chat/runs/run_1/events') {
			server.connections++
			const start = [
				{
					type: 'tool',
					id: 'c1',
					tool: 'tasks_create',
					state: 'started',
				},
				{
					type: 'approval',
					id: 'p1',
					tool: 'tasks_create',
					arguments: {
						title: 'Buy milk',
						project: 1,
						description: 'Two bottles',
					},
				},
			]
			// Until there is a decision, the connection drops: the page has to come back on its own.
			const rest = server.decision === undefined ? [] : [
				{
					type: 'approval_settled',
					id: 'p1',
				},
				{
					type: 'tool',
					id: 'c1',
					tool: 'tasks_create',
					state: server.decision ? 'done' : 'failed',
				},
				{
					type: 'text',
					text: 'O',
				},
				{
					type: 'done',
					text: server.decision ? 'Okay, I added it:\n[[12|Buy milk]]' : 'Okay, I left it.',
				},
			]
			return route.fulfill({
				contentType: 'text/event-stream',
				body: events(...start, ...rest),
			})
		}
		if (call === 'POST /agents/chat/runs/run_1/approval') {
			const body = request.postDataJSON() as {id: string, approve: boolean}
			server.sent.push(body)
			server.decision = body.approve
			return route.fulfill({status: 204})
		}
		if (call === 'POST /voice/transcribe') return json({text: 'Remind me to buy milk'})
		if (call === 'GET /agents/chat/sessions') {
			return json({
				items: [
					{
						id: 7,
						title: 'Weekend in Hamburg',
						run_id: 'run_0',
						updated: new Date().toISOString(),
					},
					...(server.main ? [{
						id: 8,
						title: 'Good morning',
						main: true,
						hermes_session: 'opentick-main',
						run_id: 'run_0',
						unread: server.unread,
						updated: new Date().toISOString(),
					}] : []),
				],
				total_pages: 1,
			})
		}
		if (call === 'GET /agents/chat/sessions/8') {
			server.unread = false
			return json({
				id: 8,
				run_id: 'run_0',
				title: 'Good morning',
				running: false,
				messages: server.main ?? [],
			})
		}
		if (call === 'GET /agents/chat/sessions/7') {
			return json({
				id: 7,
				run_id: 'run_0',
				title: 'Weekend in Hamburg',
				running: false,
				messages: [
					{
						id: 1,
						role: 'user',
						text: 'Weekend in Hamburg',
					},
					{
						id: 2,
						role: 'assistant',
						text: 'Take the harbour ferry.',
					},
				],
			})
		}
		if (request.method() === 'GET') {
			return json({
				items: [],
				total_pages: 1,
			})
		}
		return json({}, 404)
	})
	await page.addInitScript(() => localStorage.setItem('tt.token', 'test'))
	await page.goto('/tasks/today')
	await expect(page.locator('.qa input')).toBeVisible()
	return server
}

async function openAiSettings(page: Page) {
	await page.locator('body').press('g')
	await page.locator('body').press('s')
	const dialog = page.getByRole('dialog', {name: 'Settings'})
	await dialog.locator('.nav-item').filter({hasText: 'AI Features'}).click()
	return dialog
}

const chatLink = (page: Page) => page.getByRole('link', {
	name: 'Chat',
	exact: true,
})

async function ask(page: Page) {
	await chatLink(page).click()
	await page.getByPlaceholder('Ask about your tasks').fill('Remind me to buy milk')
	await page.keyboard.press('Enter')
}

test('shows nothing of Hermes unless the server offers it', async ({page}) => {
	await signIn(page, 'missing')
	await expect(chatLink(page)).toHaveCount(0)
	const dialog = await openAiSettings(page)
	await expect(dialog.getByRole('heading', {name: 'Instinct'})).toBeVisible()
	await expect(dialog.getByText('Hermes')).toHaveCount(0)
})

test('connects to Hermes in the settings and turns it off again', async ({page}) => {
	await signIn(page, 'offered')
	await expect(chatLink(page)).toHaveCount(0)
	const dialog = await openAiSettings(page)
	await dialog.getByLabel('Address', {exact: true}).fill('http://hermes:8642')
	await dialog.locator('#hermes-key').fill('wrong')
	await dialog.getByRole('button', {name: 'Connect'}).click()
	await expect(dialog.getByRole('alert')).toHaveText('Hermes refused the API key.')

	await dialog.locator('#hermes-key').fill('right')
	await dialog.getByRole('button', {name: 'Connect'}).click()
	const toggle = dialog.getByRole('switch', {name: 'Use in the chat'})
	await expect(toggle).toBeChecked()
	await expect(chatLink(page)).toHaveCount(1)

	await toggle.click()
	await expect(toggle).not.toBeChecked()
	await expect(chatLink(page)).toHaveCount(0)
})

test('asks before a change, survives a lost connection and shows the new task', async ({page}) => {
	const server = await signIn(page, 'connected')
	await ask(page)
	const card = page.getByRole('region', {name: 'Create a task'})
	await expect(card).toContainText('Two bottles')
	await expect(card).toContainText('Inbox')
	await expect.poll(() => server.connections).toBeGreaterThan(1)
	await expect(card).toHaveCount(1)

	await card.getByRole('button', {name: 'Approve'}).click()
	await expect(card).toContainText('Approved')
	await expect(page.locator('[data-task-id="12"]')).toContainText('Buy milk')
	expect(server.sent[0]).toMatchObject({message: 'Remind me to buy milk'})
	expect(server.sent[1]).toEqual({
		id: 'p1',
		approve: true,
	})
	await expect(page.getByRole('button', {
		name: 'Send',
		exact: true,
	})).toBeVisible()
})

test('denies a change', async ({page}) => {
	const server = await signIn(page, 'connected')
	await ask(page)
	const card = page.getByRole('region', {name: 'Create a task'})
	await card.getByRole('button', {name: 'Deny'}).click()
	await expect(card).toContainText('Denied')
	await expect(page.getByText('Okay, I left it.')).toBeVisible()
	expect(server.decision).toBe(false)
})

test('opens a past conversation', async ({page}) => {
	await signIn(page, 'connected')
	await chatLink(page).click()
	await page.getByRole('button', {name: 'Past conversations'}).click()
	await page.getByRole('button', {name: /Weekend in Hamburg/}).click()
	await expect(page.getByText('Take the harbour ferry.')).toBeVisible()
})

const morning: Server['main'] = [
	{
		id: 1,
		role: 'user',
		text: 'Good morning',
	},
	{
		id: 2,
		role: 'assistant',
		text: 'Morning! Two tasks today.',
	},
]

test('goes on with the lasting conversation and shows what Hermes wrote on its own', async ({page}) => {
	const server = await signIn(page, 'connected', [...morning])
	await expect(chatLink(page).getByRole('status')).toHaveCount(0)
	server.unread = true
	await page.reload()
	await expect(chatLink(page).getByRole('status')).toBeVisible()
	await chatLink(page).click()
	await expect(page.getByText('Morning! Two tasks today.')).toBeVisible()
	await expect(chatLink(page).getByRole('status')).toHaveCount(0)
	await expect(page.getByRole('button', {name: 'New chat'})).toHaveCount(0)
})

test('shows messages from a messenger without a reload', async ({page}) => {
	const server = await signIn(page, 'connected', [...morning])
	await chatLink(page).click()
	await expect(page.getByText('Morning! Two tasks today.')).toBeVisible()
	server.main!.push({
		id: 3,
		role: 'user',
		text: 'Sent from my phone',
	}, {
		id: 4,
		role: 'assistant',
		text: 'Got it on the phone.',
	})
	await expect(page.getByText('Got it on the phone.')).toBeVisible({timeout: 10_000})
	await expect(page.getByText('Sent from my phone')).toHaveCount(1)
	await expect(page.getByText('Good morning')).toHaveCount(1)

	// Compressing gives messages new ids. Nothing may show twice.
	server.main = server.main!.map(m => ({
		...m,
		id: m.id + 100,
	}))
	server.main.push({
		id: 200,
		role: 'assistant',
		text: 'After compressing.',
	})
	await expect(page.getByText('After compressing.')).toBeVisible({timeout: 10_000})
	await expect(page.getByText('Good morning')).toHaveCount(1)
})

test('does not repeat its own exchange once Hermes has stored it', async ({page}) => {
	const server = await signIn(page, 'connected', [...morning])
	await ask(page)
	await page.getByRole('region', {name: 'Create a task'}).getByRole('button', {name: 'Deny'}).click()
	await expect(page.getByText('Okay, I left it.')).toBeVisible()
	server.main!.push({
		id: 3,
		role: 'user',
		text: 'Remind me to buy milk',
	}, {
		id: 4,
		role: 'assistant',
		text: 'Okay, I left it.',
	}, {
		id: 5,
		role: 'user',
		text: 'Sent from my phone',
	})
	await expect(page.getByText('Sent from my phone')).toBeVisible({timeout: 10_000})
	await expect(page.getByText('Okay, I left it.')).toHaveCount(1)
	await expect(page.getByText('Remind me to buy milk')).toHaveCount(1)
	await expect(page.getByRole('region', {name: 'Create a task'})).toContainText('Denied')
})

test('asks Hermes about a task', async ({page}) => {
	const server = await signIn(page, 'connected', [...morning])
	await page.getByRole('button', {name: /^Inbox/}).click()
	await page.locator('[data-task-id="12"]').click({button: 'right'})
	await page.getByRole('button', {name: 'Ask Hermes about this'}).click()
	await expect(page.locator('.about')).toContainText('Buy milk')
	await page.getByPlaceholder('Ask about your tasks').fill('Where is it cheapest?')
	await page.keyboard.press('Enter')
	await expect.poll(() => server.sent[0]).toMatchObject({message: '[[12|Buy milk]]\nWhere is it cheapest?'})
	await expect(page.locator('.about')).toHaveCount(0)
	await expect(page.locator('.msg.user [data-task-id="12"]')).toBeVisible()
})

/** Dictates into the field next to the microphone, with a made-up recorder. */
async function dictate(page: Page) {
	await page.evaluate(() => {
		navigator.mediaDevices.getUserMedia = async () => new AudioContext().createMediaStreamDestination().stream
	})
	await page.getByRole('button', {name: 'Dictate'}).click()
	await page.getByRole('button', {name: 'Finish and transcribe'}).click()
}

test('sends a dictated message right away', async ({page}) => {
	const server = await signIn(page, 'connected')
	await chatLink(page).click()
	await dictate(page)
	await expect.poll(() => server.sent[0]).toMatchObject({message: 'Remind me to buy milk'})
	await expect(page.getByPlaceholder('Ask about your tasks')).toHaveValue('')
})

test('keeps a dictated message in the field when sending is turned off', async ({page}) => {
	const server = await signIn(page, 'connected')
	await page.locator('body').press('g')
	await page.locator('body').press('s')
	const dialog = page.getByRole('dialog', {name: 'Settings'})
	await dialog.locator('.nav-item').filter({hasText: 'More'}).click()
	await dialog.locator('.s-row').filter({hasText: 'Send dictated chat messages'}).getByRole('switch').click()
	await page.keyboard.press('Escape')
	await chatLink(page).click()
	await dictate(page)
	await expect(page.getByPlaceholder('Ask about your tasks')).toHaveValue('Remind me to buy milk')
	expect(server.sent).toHaveLength(0)
})

test('turns voice input off and on separately for the chat and for tasks', async ({page}) => {
	await signIn(page, 'connected')
	const mic = page.getByRole('button', {name: 'Dictate'})
	const dialog = page.getByRole('dialog', {name: 'Settings'})
	const toggle = async (label: string) => {
		// The chat's text field takes the focus, and shortcuts don't work in there.
		await page.evaluate(() => (document.activeElement as HTMLElement | null)?.blur())
		await page.locator('body').press('g')
		await page.locator('body').press('s')
		await dialog.locator('.nav-item').filter({hasText: 'More'}).click()
		await dialog.locator('.s-row').filter({hasText: label}).getByRole('switch').click()
		await page.keyboard.press('Escape')
		await expect(dialog).toHaveCount(0)
	}
	const quickAdd = page.locator('.qa')
	await expect(quickAdd.getByRole('button', {name: 'Dictate'})).toBeVisible()

	await toggle('Voice input for tasks')
	await expect(mic).toHaveCount(0)
	await chatLink(page).click()
	await expect(mic).toBeVisible()

	await toggle('Voice input in the chat')
	await expect(page.getByPlaceholder('Ask about your tasks')).toBeVisible()
	await expect(mic).toHaveCount(0)

	await toggle('Voice input in the chat')
	await expect(mic).toBeVisible()
})
