import test from 'node:test';
import assert from 'node:assert/strict';
import { once } from 'node:events';
import { createFamilyAiServer } from './server.mjs';

const token = 'example-test-access-token-not-a-real-secret';
async function withServer(run, overrides = {}) {
  const calls = [];
  const server = createFamilyAiServer({
    accessToken: token,
    apiKey: 'example-test-provider-key',
    fetchImpl: async (url, options) => {
      calls.push({url, options});
      return new Response(JSON.stringify({output: [{type: 'message', content: [{type: 'output_text', text: 'Planera i förväg.'}]}]}), {status: 200});
    },
    ...overrides,
  });
  server.listen(0, '127.0.0.1');
  await once(server, 'listening');
  try {
    await run('http://127.0.0.1:' + server.address().port + '/ask', calls);
  } finally {
    server.closeAllConnections();
    await new Promise(resolve => server.close(resolve));
  }
}
function ask(url, text, access = token) {
  return fetch(url, {method: 'POST', headers: {'content-type': 'application/json', authorization: 'Bearer ' + access}, body: JSON.stringify({text})});
}

test('authorized request sends only approved text, does not request storage', async () => {
  await withServer(async (url, calls) => {
    const response = await ask(url, 'Vad ska vi planera?');
    assert.equal(response.status, 200);
    assert.deepEqual(await response.json(), {text: 'Planera i förväg.'});
    assert.equal(calls.length, 1);
    const payload = JSON.parse(calls[0].options.body);
    assert.equal(payload.input, 'Vad ska vi planera?');
    assert.equal(payload.store, false);
    assert.equal(calls[0].url, 'https://api.openai.com/v1/responses');
  });
});
test('rejects unauthorized and oversized text before upstream', async () => {
  await withServer(async (url, calls) => {
    assert.equal((await ask(url, 'text', 'wrong')).status, 401);
    assert.equal((await ask(url, 'x'.repeat(6001))).status, 400);
    assert.equal(calls.length, 0);
  });
});
test('daily limit prevents additional provider requests', async () => {
  await withServer(async (url, calls) => {
    assert.equal((await ask(url, 'one')).status, 200);
    assert.equal((await ask(url, 'two')).status, 429);
    assert.equal(calls.length, 1);
  }, {maxPerDay: 1});
});
test('missing server configuration is rejected', () => {
  assert.throws(() => createFamilyAiServer({accessToken: 'short', apiKey: 'fake'}));
  assert.throws(() => createFamilyAiServer({accessToken: token, apiKey: ''}));
});
