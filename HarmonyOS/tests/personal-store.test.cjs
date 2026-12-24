const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { stripTypeScriptTypes } = require('node:module');
const path = require('node:path');
const test = require('node:test');
const { runInNewContext } = require('node:vm');
const policy = require('../entry/src/main/ets/common/storage/RecordPolicy.ts');

const file = path.resolve(__dirname, '../entry/src/main/ets/common/storage/PersonalStore.ets');
const source = stripTypeScriptTypes(readFileSync(file, 'utf8')
  .replace(/^import .*$/gm, '')
  .replace(/^export (?=class|interface)/gm, ''));
const record = { mediaKey: 'film', title: '影片', coverUrl: '', episodeKey: 'first', position: 300, duration: 500, updatedAt: 1 };

test('reading personal records waits for queued commits and keeps prior data on failure', async () => {
  const files = new Map();
  const renameStarted = Promise.withResolvers();
  const finishRename = Promise.withResolvers();
  let failWrites = false;
  let failReads = false;
  const fileIo = {
    OpenMode: { WRITE_ONLY: 1, CREATE: 2, TRUNC: 4 },
    readTextSync(filePath) {
      if (failReads) throw new Error('read io failed');
      if (!files.has(filePath)) throw { code: 13900002 };
      return files.get(filePath);
    },
    async open(filePath) { return { fd: filePath }; },
    async write(fd, data) {
      files.set(fd, data);
      return Buffer.byteLength(data);
    },
    async fsync() {},
    async close() {},
    async rename(from, to) {
      renameStarted.resolve();
      await finishRename.promise;
      if (failWrites) throw new Error('rename failed');
      files.set(to, files.get(from));
      files.delete(from);
    },
  };
  const store = runInNewContext(source + '\nPersonalStore', {
    ...policy,
    fileIo,
    hilog: { warn() {} },
    preferences: { getPreferencesSync: () => ({ getSync: key => key === 'history' ? JSON.stringify([record]) : '[]' }) },
    util: { TextEncoder: class { encodeInto(value) { return Buffer.from(value); } } },
  }, { filename: file });
  store.initialize({ filesDir: '/files' });

  const historyWrite = store.history({ ...record, position: 0 });
  const favoriteWrite = store.favorite(record);
  await renameStarted.promise;

  let didRead = false;
  const read = store.readPersonal().then(records => {
    didRead = true;
    return records;
  });
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(didRead, false);
  finishRename.resolve();

  const saved = await read;
  await Promise.all([historyWrite, favoriteWrite]);
  assert.equal(saved.history[0].position, 0);
  assert.equal(saved.favorites[0].mediaKey, 'film');

  failWrites = true;
  const failedWrite = assert.rejects(store.favorite(record), /rename failed/);
  const afterFailure = await store.readPersonal();
  await failedWrite;
  assert.equal(afterFailure.favorites[0].mediaKey, 'film');

  failWrites = false;
  await store.history({ ...record, mediaKey: 'film2', updatedAt: 2 });
  failReads = true;
  await assert.rejects(store.removeHistory('film'), /read io failed/);
  failReads = false;
  const afterReadFailure = await store.readPersonal();
  assert.deepEqual([...afterReadFailure.history].map(item => item.mediaKey), ['film2', 'film']);

  await store.removeHistory('film');
  const afterRemove = await store.readPersonal();
  assert.deepEqual([...afterRemove.history].map(item => item.mediaKey), ['film2']);
});
