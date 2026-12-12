import { test } from 'node:test';
import assert from 'node:assert/strict';
import { currentDocumentProblems } from './current-docs.mjs';

const docs = {
  version: { versionName: '3.1.0', versionCode: 127 },
  product: '正式版本：v3.1.0，versionCode 127。\n[发布记录](docs/releases/v3.1.0.md)',
  todo: '正式版本：[v3.1.0 / 127](releases/v3.1.0.md)。',
  delivery: '## 原始报告\n候选待生成，尚未创建 v3.1.0 Release。\n## 两个包\n两包完成。\n## 发布与关闭\n已发布。',
};

test('accepts matching summaries while preserving old failure logs', () =>
  assert.deepEqual(currentDocumentProblems(docs), []));

test('rejects a stale current product release', () =>
  assert.ok(currentDocumentProblems({ ...docs, product: docs.product.replace('3.1.0', '3.0.0') }).length >= 1));

test('rejects simultaneous drift of BLOCKCOLC.md and TODO.md against version.json', () => {
  const drifted = currentDocumentProblems({
    ...docs,
    version: { versionName: '3.2.0', versionCode: 141 },
  });
  assert.equal(drifted.length, 2);
});

test('rejects pending placeholders in delivery release sections even without 已发布 suffix', () =>
  assert.equal(currentDocumentProblems({ ...docs, delivery: docs.delivery + '\n尚未创建 v3.1.0 Release。' }).length, 1));

test('does not confuse a new worktree version with the last formal release', () =>
  assert.deepEqual(currentDocumentProblems({ ...docs, todo: docs.todo + '\n工作树正在开发 v3.2.0 / 141。' }), []));
