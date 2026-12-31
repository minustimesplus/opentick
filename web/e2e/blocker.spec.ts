import {expect, test, type Page} from '@playwright/test'

/** Stands in for the desktop app and its root helper, whose rules are tested in blocker/. */
async function openBlocker(page: Page, installed: boolean) {
	await page.addInitScript(isInstalled => {
		let lists: Record<string, unknown>[] = []
		const status = () => ({
			status: {
				version: 1,
				now: new Date().toISOString(),
				lists,
				events: [],
				guarded: true,
			},
		})
		const change = (id: string, active: object | null) => {
			lists = lists.map(l => l.id === id ? {...l, active} : l)
		}
		Object.assign(window, {
			ttDesktop: {
				getServerUrl: async () => '',
				onUpdateReady: () => {},
				blocker: {
					setup: async () => ({
						installed: isInstalled,
						installable: true,
						version: 1,
					}),
					install: async () => {
						isInstalled = true
						return {}
					},
					apps: async () => [{
						name: 'Chess',
						rules: [{
							kind: 'dir',
							value: '/opt/chess',
						}],
						icon: null,
					}],
					request: async (body: {op: string, id: string, minutes: number, password: string, list: object}) => {
						if (!isInstalled) return {error: 'unreachable'}
						if (body.op === 'save') {
							lists = [{
								...body.list,
								id: 'a',
								active: null,
							}]
						}
						if (body.op === 'on') {
							change(body.id, {
								source: 'manual',
								started: new Date().toISOString(),
								until: new Date(Date.now() + body.minutes * 60_000).toISOString(),
								unlock_ready: null,
								restarted: false,
								retry_at: null,
							})
						}
						if (body.op === 'off') {
							if (body.password !== 'hunter22') {
								return {
									...status(),
									error: 'wrong_password',
								}
							}
							change(body.id, null)
						}
						return status()
					},
				},
			},
		})
	}, installed)
	await page.goto('/')
	await page.getByRole('button', {name: 'Use without an account'}).click()
	await page.locator('.rail a[href="/blocker"]').click()
}

test('installs the helper', async ({page}) => {
	await openBlocker(page, false)
	await page.getByRole('button', {name: 'Install helper'}).click()
	await expect(page.getByText('No block lists yet')).toBeVisible()
})

test('turns a list on, and off again only with its password', async ({page}) => {
	await openBlocker(page, true)
	await page.getByRole('button', {name: 'Add block list'}).last().click()
	await page.getByLabel('Name').fill('Fun')
	await page.getByLabel('Websites').fill('https://www.reddit.com/r/all\nnonsense')
	await page.getByRole('button', {name: 'Save'}).click()
	await expect(page.getByRole('alert')).toContainText('nonsense')
	await page.getByLabel('Websites').fill('https://www.reddit.com/r/all')
	await page.getByLabel('Chess').check()
	// The toggle must not submit the form it is in.
	await page.getByRole('switch', {name: 'Turn on while focusing'}).click()
	await page.getByRole('checkbox', {name: 'Password'}).check()
	await page.getByRole('textbox', {name: 'Password'}).fill('hunter22')
	await page.getByRole('button', {name: 'Save'}).click()

	const card = page.locator('.card', {hasText: 'Fun'})
	const toggle = card.getByRole('switch')
	await expect(card).toContainText('1 website · 1 app')
	await toggle.click()
	await page.getByRole('radio', {name: '2 h'}).click()
	await page.getByRole('button', {name: 'Turn on', exact: true}).click()
	await expect(toggle).toBeChecked()

	await toggle.click()
	await page.getByLabel('Enter the password').fill('guess')
	await page.getByRole('button', {name: 'Turn off'}).click()
	await expect(page.getByRole('alert')).toContainText('Wrong password')
	await page.getByLabel('Enter the password').fill('hunter22')
	await page.getByRole('button', {name: 'Turn off'}).click()
	await expect(toggle).not.toBeChecked()
})
