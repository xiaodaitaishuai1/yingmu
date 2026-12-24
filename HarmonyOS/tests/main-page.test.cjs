const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { stripTypeScriptTypes } = require('node:module');
const path = require('node:path');
const test = require('node:test');
const { runInNewContext } = require('node:vm');

const file = path.resolve(__dirname, '../entry/src/main/ets/pages/MainPage.ets');
const source = readFileSync(file, 'utf8');
// Run the page methods without ArkUI's decorators and declarative build syntax.
function createPage(PersonalStore) {
  const methods = source.slice(source.indexOf('  aboutToAppear()'), source.indexOf('  @Builder'));
  const Page = runInNewContext(stripTypeScriptTypes('(class MainPage {\n' + methods + '})'),
    { PersonalStore, hilog: { warn() {} } }, { filename: file });
  return Object.assign(new Page(), {
    query: '', selectedTab: 0, sections: [], status: '正在加载…', failedRemovals: []
  });
}

test('scroll lock follows the visible catalog skeleton across tabs and searches', () => {
  const page = createPage();
  assert.match(source, /if \(this\.showCatalogSkeleton\(\)\)/);
  assert.match(source, /\.scrollable\(this\.showCatalogSkeleton\(\) \? ScrollDirection.None : ScrollDirection.Vertical\)/);
  assert.equal(page.showCatalogSkeleton(), true);
  page.selectedTab = 2;
  assert.equal(page.showCatalogSkeleton(), false);
  page.selectedTab = 1;
  assert.equal(page.showCatalogSkeleton(), true);
  page.query = 'film';
  assert.equal(page.showCatalogSkeleton(), false);
  page.query = '';
  page.sections = [{}];
  assert.equal(page.showCatalogSkeleton(), false);
  page.sections = [];
  page.status = '加载失败';
  assert.equal(page.showCatalogSkeleton(), false);
});

test('retry removes only the selected failed record without reloading the catalog', async () => {
  let history = ['a', 'b', 'c'].map(mediaKey => ({ mediaKey }));
  const calls = [];
  const page = createPage({
    async removeHistory(key) {
      calls.push(key);
      if (calls.length <= 2) throw new Error('write failed');
      history = history.filter(record => record.mediaKey !== key);
    },
    async readPersonal() { return { history, favorites: [] }; }
  });
  assert.match(source, /Button\('重试删除'\)[^;]+this\.removeHistory\(record\.mediaKey\)/);
  await page.reloadPersonal();
  await page.removeHistory('a');
  await page.removeHistory('b');
  assert.deepEqual(page.failedHistory().map(record => record.mediaKey), ['a', 'b']);
  await page.removeHistory(page.failedHistory()[1].mediaKey);
  assert.deepEqual(page.failedHistory().map(record => record.mediaKey), ['a']);
  assert.deepEqual(page.history.map(record => record.mediaKey), ['a', 'c']);
  assert.deepEqual(calls, ['a', 'b', 'b']);
  assert.equal(page.status, '正在加载…');
});
