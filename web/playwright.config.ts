import {defineConfig} from '@playwright/test'

const PORT = 5190

export default defineConfig({
	testDir: 'e2e',
	fullyParallel: true,
	forbidOnly: !!process.env.CI,
	retries: process.env.CI ? 1 : 0,
	use: {
		baseURL: `http://localhost:${PORT}`,
		locale: 'en-US',
		viewport: {width: 1280, height: 800},
		actionTimeout: 5_000,
		trace: 'retain-on-failure',
		launchOptions: {executablePath: process.env.PLAYWRIGHT_CHROMIUM || undefined},
	},
	webServer: {
		command: `npx vite --port ${PORT} --strictPort`,
		port: PORT,
		reuseExistingServer: false,
	},
})
