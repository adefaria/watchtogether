import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { WebSocket } from 'ws';
import { createWatchTogetherServer } from '../src/server.js';

function createTempDataFile() {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'wt-test-'));
  return { dir, dataFile: path.join(dir, 'rooms.json') };
}

async function startTestServer(opts = {}) {
  const { dir, dataFile } = opts.dataFile
    ? { dir: path.dirname(opts.dataFile), dataFile: opts.dataFile }
    : createTempDataFile();
  const { server, wss, store } = createWatchTogetherServer({
    dataFile,
    seedRooms: opts.seedRooms || [],
  });

  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const addr = server.address();
  const baseUrl = `http://127.0.0.1:${addr.port}`;
  const wsUrl = `ws://127.0.0.1:${addr.port}/ws`;

  return {
    dir,
    dataFile,
    baseUrl,
    wsUrl,
    store,
    async close() {
      for (const client of wss.clients) {
        client.terminate();
      }
      await new Promise((resolve) => wss.close(resolve));
      await new Promise((resolve) => server.close(resolve));
    },
  };
}

function connectWs(wsUrl) {
  return new Promise((resolve, reject) => {
    const ws = new WebSocket(wsUrl);
    const queue = [];
    const waiters = [];

    ws.on('message', (data) => {
      const parsed = JSON.parse(data.toString('utf8'));
      if (waiters.length > 0) {
        const waiter = waiters.shift();
        waiter(parsed);
      } else {
        queue.push(parsed);
      }
    });

    ws.nextMessage = (timeoutMs = 2000) => {
      if (queue.length > 0) {
        return Promise.resolve(queue.shift());
      }
      return new Promise((res, rej) => {
        const timer = setTimeout(() => rej(new Error('Timed out waiting for WS message')), timeoutMs);
        waiters.push((msg) => {
          clearTimeout(timer);
          res(msg);
        });
      });
    };

    ws.sendJson = (obj) => ws.send(JSON.stringify(obj));

    ws.on('open', () => resolve(ws));
    ws.on('error', reject);
  });
}

test('REST CRUD and room persistence across restarts', async () => {
  const { dir, dataFile } = createTempDataFile();
  let srv = await startTestServer({ dataFile, seedRooms: ['Andrew & Silvia'] });

  try {
    const healthRes = await fetch(`${srv.baseUrl}/health`);
    assert.equal(healthRes.status, 200);
    const health = await healthRes.json();
    assert.equal(health.ok, true);
    assert.equal(health.rooms, 1);

    const createRes = await fetch(`${srv.baseUrl}/api/rooms`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ name: 'Movie Night', backend: 'jellyfin' }),
    });
    assert.equal(createRes.status, 201);
    const created = await createRes.json();
    assert.equal(created.room.name, 'Movie Night');
    assert.equal(created.room.id, 'movie-night');
    assert.equal(created.room.backend, 'jellyfin');
  } finally {
    await srv.close();
  }

  // Restart server with same dataFile and verify rooms persisted
  srv = await startTestServer({ dataFile });
  try {
    const listRes = await fetch(`${srv.baseUrl}/api/rooms`);
    const list = await listRes.json();
    assert.equal(list.rooms.length, 2);
    assert.deepEqual(
      list.rooms.map((r) => r.name),
      ['Andrew & Silvia', 'Movie Night']
    );

    const delRes = await fetch(`${srv.baseUrl}/api/rooms/movie-night`, { method: 'DELETE' });
    assert.equal(delRes.status, 200);

    const afterDel = await (await fetch(`${srv.baseUrl}/api/rooms`)).json();
    assert.equal(afterDel.rooms.length, 1);
  } finally {
    await srv.close();
    fs.rmSync(dir, { recursive: true, force: true });
  }
});

test('WebSocket JOIN, LOAD, PLAY, PAUSE, SEEK, BUFFERING, and permanent room survival on disconnect', async () => {
  const srv = await startTestServer({ seedRooms: ['Andrew & Silvia'] });
  const roomId = 'andrew-silvia';

  const ws1 = await connectWs(srv.wsUrl);
  const ws2 = await connectWs(srv.wsUrl);

  try {
    // TV 1 joins
    ws1.sendJson({ type: 'JOIN', roomId, name: 'Andrew TV' });
    const joined1 = await ws1.nextMessage();
    assert.equal(joined1.type, 'JOINED');
    assert.equal(joined1.room.participants.length, 1);

    // TV 2 joins
    ws2.sendJson({ type: 'JOIN', roomId, name: 'Silvia TV' });
    const joined2 = await ws2.nextMessage();
    assert.equal(joined2.type, 'JOINED');
    assert.equal(joined2.room.participants.length, 2);

    const pJoined = await ws1.nextMessage();
    assert.equal(pJoined.type, 'ROOM_STATE');
    assert.equal(pJoined.reason, 'PARTICIPANT_JOINED');
    assert.equal(pJoined.room.participants.length, 2);

    // TV 1 loads a movie
    ws1.sendJson({
      type: 'LOAD',
      backend: 'plex',
      itemId: '12345',
      title: 'The Matrix',
      subtitle: '1999',
      durationMs: 8160000,
    });
    const load1 = await ws1.nextMessage();
    const load2 = await ws2.nextMessage();
    assert.equal(load1.reason, 'LOAD');
    assert.equal(load2.room.title, 'The Matrix');
    assert.equal(load2.room.itemId, '12345');
    assert.equal(load2.room.isPlaying, false);

    // TV 1 plays
    ws1.sendJson({ type: 'PLAY', positionMs: 1000 });
    const play1 = await ws1.nextMessage();
    const play2 = await ws2.nextMessage();
    assert.equal(play1.reason, 'PLAY');
    assert.equal(play2.room.isPlaying, true);
    assert.equal(play2.room.positionMs, 1000);

    // TV 2 buffers
    ws2.sendJson({ type: 'BUFFERING', buffering: true, positionMs: 1200 });
    const buf1 = await ws1.nextMessage();
    await ws2.nextMessage();
    assert.equal(buf1.reason, 'BUFFERING');
    const silvia = buf1.room.participants.find((p) => p.name === 'Silvia TV');
    assert.equal(silvia.buffering, true);

    // TV 2 seeks
    ws2.sendJson({ type: 'SEEK', positionMs: 60000 });
    const seek1 = await ws1.nextMessage();
    await ws2.nextMessage();
    assert.equal(seek1.reason, 'SEEK');
    assert.equal(seek1.room.positionMs, 60000);

    // TV 1 pauses
    ws1.sendJson({ type: 'PAUSE', positionMs: 62500 });
    const pause1 = await ws1.nextMessage();
    const pause2 = await ws2.nextMessage();
    assert.equal(pause1.reason, 'PAUSE');
    assert.equal(pause2.room.isPlaying, false);
    assert.equal(pause2.room.positionMs, 62500);

    // Disconnect both clients; permanent room must remain intact with media state
    ws1.close();
    const leftMsg = await ws2.nextMessage();
    assert.equal(leftMsg.reason, 'PARTICIPANT_LEFT');
    assert.equal(leftMsg.room.participants.length, 1);

    ws2.close();
    await new Promise((r) => setTimeout(r, 50));

    const roomRes = await fetch(`${srv.baseUrl}/api/rooms/${roomId}`);
    assert.equal(roomRes.status, 200);
    const { room } = await roomRes.json();
    assert.equal(room.title, 'The Matrix');
    assert.equal(room.positionMs, 62500);
    assert.equal(room.participants.length, 0);
  } finally {
    await srv.close();
    fs.rmSync(srv.dir, { recursive: true, force: true });
  }
});
