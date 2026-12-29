import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';

/**
 * Persistent JSON-backed store for permanent WatchTogether rooms.
 * Uses atomic write-then-rename so room state survives crashes and restarts.
 */
export class RoomStore {
  /**
   * @param {string} filePath
   */
  constructor(filePath) {
    this.filePath = filePath;
    /** @type {Map<string, object>} */
    this.rooms = new Map();
    this._load();
  }

  _load() {
    try {
      if (!fs.existsSync(this.filePath)) {
        fs.mkdirSync(path.dirname(this.filePath), { recursive: true });
        return;
      }
      const raw = fs.readFileSync(this.filePath, 'utf8').trim();
      if (!raw) return;
      const parsed = JSON.parse(raw);
      if (Array.isArray(parsed.rooms)) {
        for (const room of parsed.rooms) {
          if (room && room.id) {
            this.rooms.set(room.id, {
              id: room.id,
              name: String(room.name || 'Unnamed Room'),
              backend: room.backend || null,
              itemId: room.itemId || null,
              title: room.title || null,
              subtitle: room.subtitle || null,
              posterUrl: room.posterUrl || null,
              durationMs: Number.isFinite(room.durationMs) ? room.durationMs : 0,
              isPlaying: Boolean(room.isPlaying),
              positionMs: Number.isFinite(room.positionMs) ? room.positionMs : 0,
              updatedAt: Number.isFinite(room.updatedAt) ? room.updatedAt : Date.now(),
              createdAt: Number.isFinite(room.createdAt) ? room.createdAt : Date.now(),
            });
          }
        }
      }
    } catch (err) {
      console.error(`[RoomStore] Failed to load ${this.filePath}:`, err);
    }
  }

  _save() {
    const dir = path.dirname(this.filePath);
    fs.mkdirSync(dir, { recursive: true });
    const tmpPath = `${this.filePath}.${process.pid}.${Date.now()}.tmp`;
    const payload = JSON.stringify({ rooms: Array.from(this.rooms.values()) }, null, 2);
    fs.writeFileSync(tmpPath, payload, 'utf8');
    fs.renameSync(tmpPath, this.filePath);
  }

  /**
   * @returns {Array<object>}
   */
  list() {
    return Array.from(this.rooms.values()).sort((a, b) => a.createdAt - b.createdAt);
  }

  /**
   * @param {string} id
   * @returns {object|null}
   */
  get(id) {
    return this.rooms.get(id) || null;
  }

  /**
   * @param {object} opts
   * @param {string} opts.name
   * @param {string|null} [opts.backend]
   * @returns {object}
   */
  create({ name, backend = null }) {
    const trimmed = String(name || '').trim();
    if (!trimmed) {
      throw new Error('Room name is required');
    }
    const baseSlug = trimmed
      .toLowerCase()
      .replace(/[^a-z0-9]+/g, '-')
      .replace(/^-+|-+$/g, '')
      .slice(0, 32) || 'room';

    let id = baseSlug;
    if (this.rooms.has(id)) {
      id = `${baseSlug}-${crypto.randomBytes(3).toString('hex')}`;
    }

    const now = Date.now();
    const room = {
      id,
      name: trimmed,
      backend: backend || null,
      itemId: null,
      title: null,
      subtitle: null,
      posterUrl: null,
      durationMs: 0,
      isPlaying: false,
      positionMs: 0,
      updatedAt: now,
      createdAt: now,
    };
    this.rooms.set(id, room);
    this._save();
    return room;
  }

  /**
   * @param {string} id
   * @param {Partial<object>} patch
   * @returns {object|null}
   */
  update(id, patch) {
    const room = this.rooms.get(id);
    if (!room) return null;
    Object.assign(room, patch);
    this._save();
    return room;
  }

  /**
   * @param {string} id
   * @returns {boolean}
   */
  delete(id) {
    const deleted = this.rooms.delete(id);
    if (deleted) {
      this._save();
    }
    return deleted;
  }
}
