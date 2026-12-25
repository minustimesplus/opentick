import {expect, test, type Page} from '@playwright/test'

const row = (page: Page, title: string) => page.locator('[data-task-id]').filter({hasText: title})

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
