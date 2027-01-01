const {test} = require('node:test')
const assert = require('node:assert')
const {isLoopbackHost, requestPath} = require('./loopback')

test('requestPath decodes the path', () => {
	assert.equal(requestPath('/a%20b?c=%'), '/a b')
	assert.equal(requestPath('/api/v2/tasks'), '/api/v2/tasks')
})

test('requestPath refuses malformed targets instead of throwing', () => {
	for (const target of ['/%', '/%zz', '/%ff', '//', 'http://']) assert.equal(requestPath(target), null, target)
})

test('isLoopbackHost only accepts this server', () => {
	assert.ok(isLoopbackHost('127.0.0.1:45780', 45780))
	assert.ok(isLoopbackHost('localhost:45780', 45780))
	for (const host of [undefined, '', 'evil.test:45780', '127.0.0.1:1', '127.0.0.1', '127.0.0.1.evil.test:45780']) {
		assert.ok(!isLoopbackHost(host, 45780), String(host))
	}
})
