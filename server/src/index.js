import path from 'node:path';
import { createWatchTogetherServer } from './server.js';

const PORT = Number.parseInt(process.env.PORT || '8090', 10);
const DATA_FILE = process.env.DATA_FILE || path.resolve(process.cwd(), 'data', 'rooms.json');
const SEED_ROOMS = (process.env.SEED_ROOMS || 'WatchTogether')
  .split(',')
  .map((s) => s.trim())
  .filter(Boolean);

const { server } = createWatchTogetherServer({
  dataFile: DATA_FILE,
  seedRooms: SEED_ROOMS,
});

server.listen(PORT, '0.0.0.0', () => {
  console.log(`WatchTogether Room Server listening on http://0.0.0.0:${PORT} (data: ${DATA_FILE})`);
});
