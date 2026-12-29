import http from 'node:http';
import crypto from 'node:crypto';
import express from 'express';
import { WebSocketServer, WebSocket } from 'ws';
import { RoomStore } from './store.js';

/**
 * Create the WatchTogether HTTP + WebSocket server.
 * @param {object} options
 * @param {string} options.dataFile
 * @param {string[]} [options.seedRooms]
 */
export function createWatchTogetherServer({ dataFile, seedRooms = [] }) {
  const store = new RoomStore(dataFile);

  if (store.list().length === 0 && seedRooms.length > 0) {
    for (const name of seedRooms) {
      if (name && name.trim()) {
        store.create({ name: name.trim() });
      }
    }
  }

  /**
   * Live participants per roomId: Map<roomId, Map<clientId, { ws, clientId, name, buffering, positionMs, lastSeen }>>
   * @type {Map<string, Map<string, object>>}
   */
  const roomClients = new Map();

  function getParticipantsList(roomId) {
    const clients = roomClients.get(roomId);
    if (!clients) return [];
    return Array.from(clients.values()).map((c) => ({
      clientId: c.clientId,
      name: c.name,
      buffering: Boolean(c.buffering),
      positionMs: c.positionMs,
    }));
  }

  function serializeRoom(room) {
    const now = Date.now();
    const projectedPositionMs = room.isPlaying
      ? Math.max(0, room.positionMs + (now - room.updatedAt))
      : Math.max(0, room.positionMs);

    return {
      ...room,
      projectedPositionMs,
      serverTime: now,
      participants: getParticipantsList(room.id),
    };
  }

  function broadcastToRoom(roomId, messageObj, excludeClientId = null) {
    const clients = roomClients.get(roomId);
    if (!clients) return;
    const payload = JSON.stringify(messageObj);
    for (const client of clients.values()) {
      if (excludeClientId && client.clientId === excludeClientId) continue;
      if (client.ws.readyState === WebSocket.OPEN) {
        client.ws.send(payload);
      }
    }
  }

  function sendJson(ws, obj) {
    if (ws.readyState === WebSocket.OPEN) {
      ws.send(JSON.stringify(obj));
    }
  }

  const app = express();
  app.use(express.json());

  app.get('/health', (_req, res) => {
    let totalClients = 0;
    for (const clients of roomClients.values()) {
      totalClients += clients.size;
    }
    res.json({
      ok: true,
      rooms: store.list().length,
      clients: totalClients,
      uptimeSec: Math.floor(process.uptime()),
    });
  });

  app.get('/api/rooms', (_req, res) => {
    const rooms = store.list().map(serializeRoom);
    res.json({ rooms });
  });

  app.get('/api/rooms/:id', (req, res) => {
    const room = store.get(req.params.id);
    if (!room) {
      return res.status(404).json({ error: 'Room not found' });
    }
    return res.json({ room: serializeRoom(room) });
  });

  app.post('/api/rooms', (req, res) => {
    try {
      const { name, backend } = req.body || {};
      const room = store.create({ name, backend });
      return res.status(201).json({ room: serializeRoom(room) });
    } catch (err) {
      return res.status(400).json({ error: err.message });
    }
  });

  app.delete('/api/rooms/:id', (req, res) => {
    const { id } = req.params;
    const existed = store.delete(id);
    if (!existed) {
      return res.status(404).json({ error: 'Room not found' });
    }
    broadcastToRoom(id, { type: 'ROOM_DELETED', roomId: id });
    const clients = roomClients.get(id);
    if (clients) {
      for (const client of clients.values()) {
        client.ws.close(1000, 'Room deleted');
      }
      roomClients.delete(id);
    }
    return res.json({ ok: true });
  });

  const server = http.createServer(app);
  const wss = new WebSocketServer({ server, path: '/ws' });

  wss.on('connection', (ws) => {
    let currentRoomId = null;
    let currentClientId = null;

    function leaveCurrentRoom() {
      if (!currentRoomId || !currentClientId) return;
      const clients = roomClients.get(currentRoomId);
      if (clients) {
        clients.delete(currentClientId);
        if (clients.size === 0) {
          roomClients.delete(currentRoomId);
        } else {
          const room = store.get(currentRoomId);
          if (room) {
            broadcastToRoom(currentRoomId, {
              type: 'ROOM_STATE',
              room: serializeRoom(room),
              reason: 'PARTICIPANT_LEFT',
              actorId: currentClientId,
            });
          }
        }
      }
      currentRoomId = null;
      currentClientId = null;
    }

    ws.on('message', (rawData) => {
      let msg;
      try {
        msg = JSON.parse(rawData.toString('utf8'));
      } catch {
        sendJson(ws, { type: 'ERROR', error: 'Invalid JSON payload' });
        return;
      }

      if (!msg || typeof msg.type !== 'string') {
        sendJson(ws, { type: 'ERROR', error: 'Missing message type' });
        return;
      }

      if (msg.type === 'JOIN') {
        const room = store.get(msg.roomId);
        if (!room) {
          sendJson(ws, { type: 'ERROR', error: 'Room not found', roomId: msg.roomId });
          return;
        }
        leaveCurrentRoom();

        currentRoomId = room.id;
        currentClientId = String(msg.clientId || crypto.randomUUID());
        const name = String(msg.name || 'TV').trim().slice(0, 40) || 'TV';

        if (!roomClients.has(room.id)) {
          roomClients.set(room.id, new Map());
        }
        roomClients.get(room.id).set(currentClientId, {
          ws,
          clientId: currentClientId,
          name,
          buffering: false,
          positionMs: 0,
          lastSeen: Date.now(),
        });

        const serialized = serializeRoom(room);
        sendJson(ws, {
          type: 'JOINED',
          clientId: currentClientId,
          room: serialized,
        });
        broadcastToRoom(
          room.id,
          {
            type: 'ROOM_STATE',
            room: serialized,
            reason: 'PARTICIPANT_JOINED',
            actorId: currentClientId,
          },
          currentClientId
        );
        return;
      }

      if (!currentRoomId || !currentClientId) {
        sendJson(ws, { type: 'ERROR', error: 'Must JOIN a room first' });
        return;
      }

      const room = store.get(currentRoomId);
      if (!room) {
        sendJson(ws, { type: 'ERROR', error: 'Room no longer exists' });
        return;
      }

      const now = Date.now();
      const clients = roomClients.get(currentRoomId);
      const clientState = clients?.get(currentClientId);
      if (clientState) {
        clientState.lastSeen = now;
      }

      switch (msg.type) {
        case 'LOAD': {
          const updated = store.update(currentRoomId, {
            backend: msg.backend || room.backend,
            itemId: msg.itemId || null,
            title: msg.title || null,
            subtitle: msg.subtitle || null,
            posterUrl: msg.posterUrl || null,
            durationMs: Number.isFinite(msg.durationMs) ? msg.durationMs : 0,
            isPlaying: Boolean(msg.autoPlay),
            positionMs: Number.isFinite(msg.positionMs) ? Math.max(0, msg.positionMs) : 0,
            updatedAt: now,
          });
          broadcastToRoom(currentRoomId, {
            type: 'ROOM_STATE',
            room: serializeRoom(updated),
            reason: 'LOAD',
            actorId: currentClientId,
          });
          break;
        }

        case 'PLAY': {
          const pos = Number.isFinite(msg.positionMs)
            ? Math.max(0, msg.positionMs)
            : room.isPlaying
              ? Math.max(0, room.positionMs + (now - room.updatedAt))
              : room.positionMs;
          const updated = store.update(currentRoomId, {
            isPlaying: true,
            positionMs: pos,
            updatedAt: now,
          });
          broadcastToRoom(currentRoomId, {
            type: 'ROOM_STATE',
            room: serializeRoom(updated),
            reason: 'PLAY',
            actorId: currentClientId,
          });
          break;
        }

        case 'PAUSE': {
          const pos = Number.isFinite(msg.positionMs)
            ? Math.max(0, msg.positionMs)
            : room.isPlaying
              ? Math.max(0, room.positionMs + (now - room.updatedAt))
              : room.positionMs;
          const updated = store.update(currentRoomId, {
            isPlaying: false,
            positionMs: pos,
            updatedAt: now,
          });
          broadcastToRoom(currentRoomId, {
            type: 'ROOM_STATE',
            room: serializeRoom(updated),
            reason: 'PAUSE',
            actorId: currentClientId,
          });
          break;
        }

        case 'SEEK': {
          if (!Number.isFinite(msg.positionMs)) {
            sendJson(ws, { type: 'ERROR', error: 'SEEK requires numeric positionMs' });
            return;
          }
          const updated = store.update(currentRoomId, {
            positionMs: Math.max(0, msg.positionMs),
            updatedAt: now,
          });
          broadcastToRoom(currentRoomId, {
            type: 'ROOM_STATE',
            room: serializeRoom(updated),
            reason: 'SEEK',
            actorId: currentClientId,
          });
          break;
        }

        case 'BUFFERING': {
          if (clientState) {
            clientState.buffering = Boolean(msg.buffering);
            if (Number.isFinite(msg.positionMs)) {
              clientState.positionMs = Math.max(0, msg.positionMs);
            }
          }
          broadcastToRoom(currentRoomId, {
            type: 'ROOM_STATE',
            room: serializeRoom(room),
            reason: 'BUFFERING',
            actorId: currentClientId,
          });
          break;
        }

        case 'PING': {
          if (clientState && Number.isFinite(msg.positionMs)) {
            clientState.positionMs = Math.max(0, msg.positionMs);
          }
          sendJson(ws, {
            type: 'PONG',
            clientTime: msg.clientTime ?? null,
            serverTime: now,
            room: serializeRoom(room),
          });
          break;
        }

        default: {
          sendJson(ws, { type: 'ERROR', error: `Unknown message type: ${msg.type}` });
        }
      }
    });

    ws.on('close', () => {
      leaveCurrentRoom();
    });

    ws.on('error', () => {
      leaveCurrentRoom();
    });
  });

  return { app, server, wss, store };
}
