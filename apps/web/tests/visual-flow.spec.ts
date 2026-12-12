import { expect, test } from '@playwright/test';
import { existsSync } from 'node:fs';
import { resolve } from 'node:path';
import { showWorldOverview } from './world-overview';
import { selectValleyFixture } from './valley-fixture';
import { waitForPreparedWorld } from './world-ready';
import { openBlueprintLibrary, openImportedBlueprints } from './blueprint-library-controls';
import { readPersistedDomainState } from './persisted-domain-state';
import { finishPaintedReportReceipt } from './focus-plan-controls';
import { openBackupActions,openSecondarySetting,openRollbackBackups } from './settings-controls';
import {openTaskEditor,switchTaskProject} from './task-management-controls';

test.beforeEach(async ({ page }) => {
  // Keep navigation and persistence checks independent of today's random
  // weather. The clock still advances; individual time-travel cases replace
  // this baseline with their own date before opening the app.
  await page.clock.install({ time: new Date('2026-07-26T12:00:00+08:00') });
});

// Local assets are optional on clean checkouts; identify packaged choices by
// their stable IDs rather than a list of author names.

async function createDefaultProject(page: import('@playwright/test').Page) {
  await page.goto('/');
  await submitProject(page);
}

async function submitProject(page: import('@playwright/test').Page) {
  await page.getByRole('button', { name: '开始建造' }).click();
  await waitForPreparedWorld(page);
}

async function openTasks(page: import('@playwright/test').Page) {
  await page.getByRole('button', { name: '任务', exact: true }).click();
}

async function startFocus(page: import('@playwright/test').Page, rounds = 1) {
  await page.getByLabel('调整本次计划').click();
  const plan = page.getByRole('dialog', { name: '安排下一轮' });
  if (rounds > 1) await plan.getByRole('button', { name: `${rounds} 轮` }).click();
  await plan.getByRole('button', { name: '确认计划' }).click();
  await page.getByRole('button', { name: `开始 ${rounds} 轮` }).click();
}

async function enableTaskEditing(page: import('@playwright/test').Page) {
  await expect(page.getByRole('button', { name: /^(编辑施工清单|结束编辑施工清单)$/ })).toBeVisible();
  const enter = page.getByRole('button', { name: '编辑施工清单', exact: true });
  if (await enter.isVisible().catch(() => false)) await enter.click();
  await expect(page.getByRole('button', { name: '结束编辑施工清单', exact: true })).toBeVisible();
}

async function replaceSubtasks(page: import('@playwright/test').Page, lines: string[]) {
  const clear = page.getByRole('button', { name: '清空小任务' });
  if (await clear.count()) await clear.click();
  const add = page.getByLabel('新增小任务');
  for (const line of lines) {
    await add.fill(line);
    await add.press('Enter');
  }
}

async function openSubtaskEditor(page: import('@playwright/test').Page, title: string) {
  await page.locator('.task-editor-row').filter({ hasText: title }).dblclick();
}

async function openDailyGoal(page: import('@playwright/test').Page) {
  await page.getByRole('button', { name: '调整今日目标' }).click();
  return page.getByRole('dialog', { name: '调整今日目标' });
}

async function interruptFocus(page: import('@playwright/test').Page, reason = '不记录') {
  await revealFocusControls(page);
  await page.getByRole('button', { name: '结束本次专注' }).click();
  await page.getByRole('button', { name: '中断本轮' }).click();
  await page.getByRole('button', { name: reason }).click();
}

async function confirmSubtaskDeletion(page: import('@playwright/test').Page, title: string) {
  const deleteButton = page.getByRole('button', { name: `删除“${title}”` });
  if (await deleteButton.count() === 0) await openSubtaskEditor(page, title);
  await deleteButton.click();
  const dialog = page.getByRole('alertdialog', { name: '删除这个小任务？' });
  await expect(dialog).toBeVisible();
  await dialog.getByRole('button', { name: '删除小任务' }).click();
  await expect(dialog).toBeHidden();
}

async function enterUncommittedComposition(
  field: import('@playwright/test').Locator,
  value: string,
) {
  await field.evaluate((element, nextValue) => {
    const input = element as HTMLInputElement | HTMLTextAreaElement;
    const prototype = input instanceof HTMLTextAreaElement
      ? HTMLTextAreaElement.prototype
      : HTMLInputElement.prototype;
    const setter = Object.getOwnPropertyDescriptor(prototype, 'value')?.set;
    input.dispatchEvent(new CompositionEvent('compositionstart', { bubbles: true }));
    setter?.call(input, nextValue);
    input.dispatchEvent(new CompositionEvent('compositionupdate', { bubbles: true, data: nextValue }));
  }, value);
}

async function enterNativeCompositionWithoutReactChange(
  field: import('@playwright/test').Locator,
  value: string,
) {
  await field.evaluate((element, nextValue) => {
    const input = element as HTMLInputElement | HTMLTextAreaElement;
    const prototype = input instanceof HTMLTextAreaElement
      ? HTMLTextAreaElement.prototype
      : HTMLInputElement.prototype;
    const setter = Object.getOwnPropertyDescriptor(prototype, 'value')?.set;
    input.dispatchEvent(new CompositionEvent('compositionstart', { bubbles: true }));
    setter?.call(input, nextValue);
  }, value);
}

async function revealFocusControls(page: import('@playwright/test').Page) {
  const endButton = page.getByRole('button', { name: '结束本次专注' });
  if (await endButton.isVisible().catch(() => false)) return;
  // Aim the double-tap at the hint paragraph, never at a fixed band offset:
  // a tap that lands on the end button would open the end dialog, and the
  // band moves between panel layouts, so pixel offsets can hit other controls.
  const hint = page.locator('.immersive-hint');
  await expect(page.locator('.world-screen')).toHaveClass(/is-focusing/);
  // Re-resolve the live element after restoration instead of caching coordinates
  // before layout settles. Retrying at an old position can press the newly
  // revealed end button (or navigation) and alter the business state.
  await hint.dblclick();
  await expect(endButton).toBeVisible();
}
test('@smoke creates a project, renders the world and persists focus state', async ({ page }, testInfo) => {
  // The hint-fade assertion adds a five-second rhythm check on top of the
  // world render and the reveal/hide cycle; the local gate machine measures
  // this between 24 and 34 seconds depending on thermal state.
  test.setTimeout(45_000);
  await page.goto('/');
  await expect(page.getByRole('heading', { name: '建立你的第一项任务' })).toBeVisible();
  await submitProject(page);
  await expect(page.getByRole('heading', { name: '我的第一座工坊' })).toBeVisible();
  const canvas = page.getByLabel('项目建筑世界');
  await expect(canvas).toBeVisible();
  const canvasPng = await canvas.screenshot();
  expect(canvasPng.byteLength).toBeGreaterThan(2_000);
  await startFocus(page);
  // The double-tap hint follows the same five-second rhythm as the end control.
  const hint = page.locator('.immersive-hint');
  await expect(hint).not.toHaveClass(/is-faded/);
  await page.waitForTimeout(5_500);
  await expect(hint).toHaveClass(/is-faded/);
  await revealFocusControls(page);
  // The revealed end control auto-hides after five seconds.
  await expect(page.getByRole('button', { name: '结束本次专注' })).toBeVisible();
  await page.waitForTimeout(5_500);
  await expect(page.getByRole('button', { name: '结束本次专注' })).toBeHidden();
  await page.reload();
  await waitForPreparedWorld(page);
  await revealFocusControls(page);
  await interruptFocus(page);
  await expect(page.getByRole('button', { name: '开始 1 轮' })).toBeVisible();
  const clearOfNavigation = await page.evaluate(() => document.querySelector('.primary')!.getBoundingClientRect().bottom <= document.querySelector('.bottom-nav')!.getBoundingClientRect().top);
  if ((await page.viewportSize())!.width < 700) expect(clearOfNavigation).toBe(true);
  await page.screenshot({ path: testInfo.outputPath('world-screen.png'), fullPage: true });
});

test('builds the selectable question mark and retains it after reload', async ({ page }) => {
  test.setTimeout(90_000); // Two cold world preparations, including a full browser reload.
  await page.goto('/');
  await page.getByRole('radio', { name: /问号雕塑/ }).check();
  const preview = page.getByRole('img', { name: /问号雕塑/ });
  await expect(preview).toHaveAttribute('data-preview-blueprint-id', 'builtin-question-mark');
  await expect.poll(async () => Number(await preview.getAttribute('data-render-calls'))).toBeGreaterThan(0);
  await page.getByLabel('大型任务').fill('建造问号');
  await submitProject(page);
  await expect(page.locator('#world-summary')).toContainText('问号雕塑');
  await page.reload();
  await waitForPreparedWorld(page);
  const { state } = await readPersistedDomainState(page);
  expect(state.projects.find(project => project.id === state.activeProjectId)?.blueprintId).toBe('builtin-question-mark');
  await expect(page.locator('#world-summary')).toContainText('问号雕塑');
});

test('previews three blueprints and persists the selected building', async ({ page }, testInfo) => {
  await page.clock.setFixedTime(new Date('2026-09-25T08:00:00Z'));
  await page.goto('/');
  const radios = page.getByRole('radio');
  await expect(page.getByRole('radio', { name: /林边工坊/ })).toBeChecked();
  const localBuiltinCount = await page.locator('label.blueprint-option input[value^="builtin-local-"]').count();
  await expect(radios).toHaveCount(4 + localBuiltinCount);

  const preview = page.getByRole('img', { name: /完整建筑预览/ });
  await expect(preview).toHaveAttribute('aria-label', /林边工坊/);
  await expect(preview).toHaveAttribute('data-preview-blueprint-id', 'builtin-small-workshop');
  await expect.poll(async () => Number(await preview.getAttribute('data-world-rebuild-count'))).toBeGreaterThan(0);
  const workshopRebuilds = Number(await preview.getAttribute('data-world-rebuild-count'));
  await preview.evaluate(element => element.scrollIntoView({ block: 'center' }));
  await page.waitForTimeout(300);
  const workshopPreview = await preview.screenshot({ path: testInfo.outputPath('workshop-preview.png') });

  await page.getByRole('radio', { name: /河岸木屋/ }).check();
  await expect(preview).toHaveAttribute('aria-label', /河岸木屋/);
  await expect(preview).toHaveAttribute('data-preview-blueprint-id', 'builtin-timber-house');
  await expect.poll(async () => Number(await preview.getAttribute('data-world-rebuild-count'))).toBeGreaterThan(workshopRebuilds);
  const timberRebuilds = Number(await preview.getAttribute('data-world-rebuild-count'));
  await preview.evaluate(element => element.scrollIntoView({ block: 'center' }));
  await page.waitForTimeout(300);
  const timberPreview = await preview.screenshot({ path: testInfo.outputPath('timber-preview.png') });

  await page.getByRole('radio', { name: /村庄礼拜堂/ }).check();
  await expect(preview).toHaveAttribute('aria-label', /村庄礼拜堂/);
  await expect(preview).toHaveAttribute('data-preview-blueprint-id', 'builtin-village-chapel');
  await expect(page.getByText('蓝图在创建后不可更换，请确认完整预览。')).toBeVisible();
  await expect.poll(async () => Number(await preview.getAttribute('data-world-rebuild-count'))).toBeGreaterThan(timberRebuilds);
  await preview.evaluate(element => element.scrollIntoView({ block: 'center' }));
  await page.waitForTimeout(300);
  const chapelPreview = await preview.screenshot({ path: testInfo.outputPath('chapel-preview.png') });
  expect(Buffer.compare(workshopPreview, timberPreview)).not.toBe(0);
  expect(Buffer.compare(timberPreview, chapelPreview)).not.toBe(0);
  expect(Buffer.compare(workshopPreview, chapelPreview)).not.toBe(0);
  await page.screenshot({ path: testInfo.outputPath('blueprint-selection.png'), fullPage: true });

  await page.getByLabel('大型任务').fill('完成视觉发布');
  await submitProject(page);
  const summary = page.locator('#world-summary');
  await expect(summary).toContainText('完成视觉发布');
  await expect(summary).toContainText('村庄礼拜堂');
  await page.reload();
  await waitForPreparedWorld(page);
  await expect(page.locator('#world-summary')).toContainText('村庄礼拜堂');
  await page.screenshot({ path: testInfo.outputPath('selected-chapel-world.png'), fullPage: true });
});

test('imports a local litematic, previews it and persists its normalized blueprint', async ({ page }, testInfo) => {
  const sample = resolve(process.cwd(), '../../litematic/bd29cade-7000-42b7-adc1-0631ce512c30.litematic');
  test.skip(!existsSync(sample), 'The real Litematic compatibility fixture stays local.');
  await page.goto('/');
  await page.getByLabel('导入 .litematic').setInputFiles(sample);
  const localBuiltinCount = await page.locator('label.blueprint-option input[value^="builtin-local-"]').count();
  await expect(page.getByRole('radio')).toHaveCount(4 + localBuiltinCount);
  await expect(page.getByText(/4,301 个方块/)).toBeVisible();
  await expect(page.getByText(/忽略 340 个实体、方块实体或计划刻/)).toBeVisible();
  const selectedImport = page.getByRole('radio').last();
  await expect(selectedImport).toBeChecked();
  await page.getByRole('button', { name: '每日奖励装饰' }).click();
  await expect(page.getByText(/奖励装饰上限为 12 x 12 x 16/)).toBeVisible();
  await expect(page.getByRole('button', { name: '加入装饰池' })).toBeDisabled();
  await page.getByRole('button', { name: '主任务建筑' }).click();

  const preview = page.getByRole('img', { name: /完整建筑预览/ });
  await page.waitForTimeout(300);
  const previewPng = await preview.screenshot({ path: testInfo.outputPath('litematic-preview.png') });
  expect(previewPng.byteLength).toBeGreaterThan(2_000);

  await page.getByLabel('大型任务').fill('导入样例建筑');
  await submitProject(page);
  await expect(page.locator('#world-summary')).toContainText('导入样例建筑');
  await page.reload();
  await waitForPreparedWorld(page);
  await expect(page.locator('#world-summary')).toContainText('导入样例建筑');
  const worldPng = await page.getByLabel('项目建筑世界').screenshot({ path: testInfo.outputPath('litematic-world.png') });
  expect(worldPng.byteLength).toBeGreaterThan(2_000);
});

test('renders a monument with the active building and restores both after deletion', async ({ page }) => {
  // This flow creates two complete 3D settlements, deletes the active project,
  // then rebuilds both from an IndexedDB safety backup. Software WebGL reaches
  // the final correct state in roughly 32 seconds during the release suite, so
  // keep the extra budget scoped to this one integration path.
  test.setTimeout(60_000);
  await page.clock.install({ time: new Date('2026-07-24T08:00:00Z') });
  await page.goto('/');
  await page.getByLabel('大型任务').fill('完成第一栋建筑');
  await replaceSubtasks(page, ['完成全部工作']);
  await submitProject(page);
  await page.getByRole('button', { name: '设置' }).click();
  await openSecondarySetting(page,'普通任务');
  await page.getByLabel('普通任务专注分钟').fill('1');
  await page.getByRole('button', { name: '计时' }).click();
  await startFocus(page);
  await page.clock.fastForward(61_000);
  await page.getByRole('button', { name: '完成小任务' }).click();
  await finishPaintedReportReceipt(page);
  await page.getByRole('button', { name: '回到聚落' }).click();

  await expect(page.locator('.setup')).toHaveCount(0);
  await page.getByRole('button', { name: '新建任务', exact: true }).click();
  await expect(page.getByRole('heading', { name: '新增任务' })).toBeVisible();
  await page.getByLabel('大型任务').fill('开始第二栋建筑');
  await replaceSubtasks(page, ['完成第二项工作']);
  await page.getByRole('radio', { name: /河岸木屋/ }).check();
  await submitProject(page);

  let summary = page.locator('#world-summary');
  await expect(summary).toContainText('完成第一栋建筑，林边工坊，纪念建筑');
  await expect(summary).toContainText('开始第二栋建筑，河岸木屋，正在建造');
  await showWorldOverview(page);
  await expect(page.getByText('海岛聚落 · 2 栋')).toBeVisible();

  await openTasks(page);
  await openTaskEditor(page);
  await page.getByRole('button', { name: '删除当前任务' }).click();
  await page.getByRole('alertdialog', { name: '删除这项任务？' }).getByRole('button', { name: '删除任务' }).click();
  await page.getByRole('button', { name: '设置' }).click();
  await openRollbackBackups(page);
  await expect(page.getByText('删除任务前备份')).toBeVisible();
  await page.locator('.rollback-list').getByRole('button', { name: '恢复', exact: true }).first().click();
  await page.getByRole('alertdialog', { name: '恢复这份备份？' }).getByRole('button', { name: '恢复备份' }).click();
  await page.getByRole('button', { name: '计时' }).click();
  summary = page.locator('#world-summary');
  await expect(summary).toContainText('完成第一栋建筑，林边工坊，纪念建筑');
  await expect(summary).toContainText('开始第二栋建筑，河岸木屋，正在建造');
});

test('adds and switches unfinished large projects without moving their buildings', async ({ page }) => {
  // This path builds two full 3D settlements, switches their ownership, then
  // enters and interrupts an immersive focus. Software WebGL consistently
  // needs about 32 seconds, so keep a scoped budget instead of weakening the
  // suite-wide timeout.
  test.setTimeout(45_000);
  await createDefaultProject(page);
  await openTasks(page);
  await page.getByRole('button', { name: '新增任务' }).click();
  await expect(page.getByRole('heading', { name: '新增任务' })).toBeVisible();
  await page.getByLabel('大型任务').fill('第二项长期工作');
  await replaceSubtasks(page, ['第二项的第一步', '第二项的第二步']);
  await page.getByRole('radio', { name: /河岸木屋/ }).check();
  await submitProject(page);

  let summary = page.locator('#world-summary');
  await expect(summary).toContainText('我的第一座工坊，林边工坊，暂停建造');
  await expect(summary).toContainText('第二项长期工作，河岸木屋，正在建造');
  await expect(summary).toContainText('海岛聚落，共 2 栋建筑');

  await openTasks(page);
  await switchTaskProject(page,'我的第一座工坊');
  await page.getByRole('button', { name: '计时' }).click();
  summary = page.locator('#world-summary');
  await expect(summary).toContainText('我的第一座工坊，林边工坊，正在建造');
  await expect(summary).toContainText('第二项长期工作，河岸木屋，暂停建造');

  await startFocus(page);
  await expect(page.locator('.app-shell')).toHaveClass(/focus-immersive/);
  await expect(page.getByRole('navigation', { name: '主导航' })).toHaveCount(0);
  await expect(page.getByRole('button', { name: '新增任务' })).toHaveCount(0);
  await interruptFocus(page);
  await openTasks(page);
  await expect(page.locator('.project-portfolio-toggle')).toBeEnabled();
  await expect(page.getByRole('button', { name: '新增任务' })).toBeEnabled();
});

test('keeps a new-project draft in memory when returning to the existing world', async ({ page }) => {
  await createDefaultProject(page);
  await openTasks(page);
  await page.getByRole('button', { name: '新增任务' }).click();

  const title = page.getByLabel('大型任务');
  await title.fill('');
  await enterNativeCompositionWithoutReactChange(title, '暂存的中文任务');
  await replaceSubtasks(page, ['整理资料', '开始实现']);
  await page.getByRole('radio', { name: /河岸木屋/ }).check();

  await page.getByRole('button', { name: '计时' }).click();
  await expect(page.getByRole('heading', { name: '我的第一座工坊' })).toBeVisible();

  await openTasks(page);
  await page.getByRole('button', { name: '新增任务' }).click();
  await expect(page.getByLabel('大型任务')).toHaveValue('暂存的中文任务');
  await expect(page.getByLabel('小任务 1')).toHaveValue('整理资料');
  await expect(page.getByLabel('小任务 2')).toHaveValue('开始实现');
  await expect(page.getByRole('radio', { name: /河岸木屋/ })).toBeChecked();

  await page.reload();
  await openTasks(page);
  await page.getByRole('button', { name: '新增任务' }).click();
  await expect(page.getByLabel('大型任务')).toHaveValue('我的第一座工坊');
  await expect(page.getByLabel('小任务 1')).toHaveValue('确定目标');
  await expect(page.getByLabel('小任务 2')).toHaveValue('完成核心工作');
  await expect(page.getByLabel('小任务 3')).toHaveValue('检查并收尾');
});

test('preserves mobile Chinese composition while selecting a project blueprint', async ({ page }) => {
  await createDefaultProject(page);
  await openTasks(page);
  await page.getByRole('button', { name: '新增任务' }).click();

  const title = page.getByLabel('大型任务');
  await title.fill('');
  await enterUncommittedComposition(title, '中文长期任务');
  await page.getByRole('button', { name: '清空小任务' }).click();
  await page.getByLabel('新增小任务').fill('占位');
  await page.getByLabel('新增小任务').press('Enter');
  const row = page.getByLabel('小任务 1');
  await enterUncommittedComposition(row, '调研需求');
  await page.getByRole('radio', { name: /河岸木屋/ }).check();

  await expect(title).toHaveValue('中文长期任务');
  await expect(row).toHaveValue('调研需求');
  await page.evaluate(() => window.scrollTo(0, document.documentElement.scrollHeight));
  if ((await page.viewportSize())!.width < 700) expect(await page.evaluate(() => window.scrollY)).toBeGreaterThan(0);
  await row.dispatchEvent('input');
  await submitProject(page);
  await expect(page.locator('#world-summary')).toContainText('中文长期任务');
  await expect.poll(() => page.evaluate(() => window.scrollY)).toBe(0);
  await expect(page.locator('.topbar')).toBeVisible();
});

test('creates a project when Android IME has not emitted a React change before blueprint selection', async ({ page }) => {
  await createDefaultProject(page);
  await openTasks(page);
  await page.getByRole('button', { name: '新增任务' }).click();

  const title = page.getByLabel('大型任务');
  await title.fill('');
  await enterNativeCompositionWithoutReactChange(title, '中文长期任务');
  await page.getByRole('button', { name: '清空小任务' }).click();
  await page.getByLabel('新增小任务').fill('占位');
  await page.getByLabel('新增小任务').press('Enter');
  const row = page.getByLabel('小任务 1');
  await enterNativeCompositionWithoutReactChange(row, '调研需求');
  await page.getByLabel('新增小任务').fill('完成实现');
  await page.getByLabel('新增小任务').press('Enter');
  await page.getByRole('radio', { name: /河岸木屋/ }).check();

  await expect(title).toHaveValue('中文长期任务');
  await expect(page.getByLabel('小任务 1')).toHaveValue('调研需求');
  await expect(page.getByLabel('小任务 2')).toHaveValue('完成实现');
  await page.getByLabel('小任务 1').dispatchEvent('input');
  await submitProject(page);
  await expect(page.locator('#world-summary')).toContainText('中文长期任务');
});

test('@smoke navigation remains usable without overlap', async ({ page }) => {
  await page.goto('/');
  await submitProject(page);
  await page.getByRole('button', { name: '任务', exact: true }).click();
  await expect(page.getByRole('heading', { name: '我的第一座工坊' })).toBeVisible();
  await page.getByRole('button', { name: '统计' }).click();
  await expect(page.getByRole('heading', { name: '专注轨迹' })).toBeVisible();
  await page.getByRole('button', { name: '设置' }).click();
  await expect(page.getByRole('heading', { name: '设置' })).toBeVisible();
  await page.evaluate(() => window.scrollTo(0, document.documentElement.scrollHeight));
  const unobstructed = await page.evaluate(() => { const last = (document.querySelector('.backup-setting') ?? document.querySelector('.setting:last-child'))!.getBoundingClientRect(); const nav = document.querySelector('.bottom-nav')!.getBoundingClientRect(); return innerWidth >= 700 ? last.left >= nav.right : last.bottom <= nav.top; });
  expect(unobstructed).toBe(true);
});

test('keeps the world renderer resident across tab switches', async ({ page }) => {
  test.setTimeout(150_000); // Drag + tab round trip through the resident renderer exceeds the default budget on loaded shared GPUs; the V23 refined far-fine terrain rebuilds heavier.
  await page.goto('/');
  await submitProject(page);
  const canvas = page.getByLabel('项目建筑世界');
  await selectValleyFixture(page);
  await expect(canvas).toHaveAttribute('data-environment-style', 'natural-valley');

  const box = await canvas.boundingBox();
  if (!box) throw new Error('World canvas has no layout box');
  const y = box.y + box.height * 0.52;
  const initialAzimuth = Number(await canvas.getAttribute('data-camera-azimuth'));
  // Keep this synthetic gesture inside one browser task. Separate Playwright
  // dispatches can be divided by a software-WebGL frame longer than the real
  // 2.5-second stale-pointer guard, correctly releasing the fake touch before
  // its move arrives. Physical pointer events are not split this way.
  await canvas.evaluate((node, gesture) => {
    const dispatch = (type: string, clientX: number, buttons: number) => node.dispatchEvent(new PointerEvent(type, {
      bubbles: true, cancelable: true, pointerId: 71, pointerType: 'touch', isPrimary: true,
      clientX, clientY: gesture.y, buttons,
    }));
    dispatch('pointerdown', gesture.startX, 1);
    dispatch('pointermove', gesture.endX, 1);
    dispatch('pointerup', gesture.endX, 0);
  }, { startX: box.x + box.width * 0.3, endX: box.x + box.width * 0.7, y });
  await expect.poll(async () => Math.abs(Number(await canvas.getAttribute('data-camera-azimuth')))).toBeGreaterThan(2);
  // A released pointer is not a settled camera. The renderer eases towards
  // its input target; capture that target rather than an arbitrary in-flight
  // frame which can legitimately continue moving after the tab round trip.
  const settledAzimuth = initialAzimuth + box.width * .4 * .011;
  await expect.poll(async () => Number(await canvas.getAttribute('data-camera-azimuth'))).toBeCloseTo(settledAzimuth, 4);
  const azimuth = await canvas.getAttribute('data-camera-azimuth');
  const identity = await canvas.evaluate(node => {
    node.dataset.residentRoundTrip = 'original';
    return { generation: node.dataset.rendererGeneration, rebuilds: node.dataset.worldRebuildCount };
  });

  await page.getByRole('button', { name: '任务', exact: true }).click();
  await expect(page.getByRole('heading', { name: '我的第一座工坊' })).toBeVisible();
  await page.getByRole('button', { name: '计时', exact: true }).click();

  // The renderer survived the round trip: same camera, no loading page, diagnostics intact.
  await expect(page.locator('.boot-page')).toHaveCount(0);
  const restoredAzimuth = Number(await canvas.getAttribute('data-camera-azimuth'));
  expect(restoredAzimuth).toBeCloseTo(Number(azimuth), 2);
  await expect(canvas).toHaveAttribute('data-resident-round-trip', 'original');
  expect(await canvas.evaluate(node => ({ generation: node.dataset.rendererGeneration, rebuilds: node.dataset.worldRebuildCount }))).toEqual(identity);
  await expect(canvas).toHaveAttribute('data-environment-style', 'natural-valley');
});

test('@smoke expired focus resumes into progress reporting and grows the building', async ({ page }, testInfo) => {
  await page.clock.install({ time: new Date('2026-07-23T08:00:00Z') });
  await page.goto('/');
  await submitProject(page);
  await startFocus(page);
  await page.clock.fastForward(45 * 60 * 1000 + 1_000);
  await expect(page.getByRole('heading', { name: '这次工作推进到哪里？' })).toBeVisible();
  await page.getByRole('button', { name: '推进至 50%' }).click();
  await finishPaintedReportReceipt(page);
  await expect(page.locator('.workbench-context')).toContainText('已完成 50%');
  await page.waitForTimeout(300);
  await page.screenshot({ path: testInfo.outputPath('building-50-percent.png'), fullPage: true });
});

test('persists focus and break preferences and exposes period statistics', async ({ page }, testInfo) => {
  await page.goto('/');
  await submitProject(page);
  await page.getByRole('button', { name: '设置' }).click();
  await openSecondarySetting(page,'普通任务');
  await expect(page.getByLabel('普通任务专注分钟')).toHaveValue('45');
  await expect(page.getByLabel('开启专注完整性')).not.toBeChecked();
  await page.getByLabel('开启专注完整性').check();
  await expect(page.getByLabel('开启专注完整性')).toBeChecked();
  await expect(page.getByLabel('允许有效离开次数')).toHaveValue('3');
  // Empty drafts restore their current value when the field loses focus.
  await openSecondarySetting(page,'保护规则与计划日');
  await page.getByLabel('允许有效离开次数').fill('');
  await expect(page.getByLabel('允许有效离开次数')).toHaveValue('');
  await page.getByRole('heading', { name: '设置' }).click();
  await expect(page.getByLabel('允许有效离开次数')).toHaveValue('3');
  await page.getByLabel('允许有效离开次数').fill('4');
  await expect(page.getByLabel('允许有效离开次数')).toHaveValue('4');
  await page.getByRole('heading', { name: '设置' }).click();
  await expect(page.getByLabel('允许有效离开次数')).toHaveValue('4');
  await openSecondarySetting(page,'普通任务');
  await page.getByLabel('普通任务专注分钟').fill('');
  await openSecondarySetting(page,'普通任务');
  await expect(page.getByLabel('普通任务专注分钟')).toHaveValue('');
  await page.getByRole('heading', { name: '设置' }).click();
  await openSecondarySetting(page,'普通任务');
  await expect(page.getByLabel('普通任务专注分钟')).toHaveValue('45');
  await openSecondarySetting(page,'普通任务');
  await page.getByLabel('普通任务专注分钟').fill('50');
  await page.getByLabel('每轮休息分钟').fill('10');
  await page.getByLabel('允许有效离开次数').fill('5');
  await expect(page.getByLabel('允许有效离开次数')).toHaveValue('5');
  await expect(page.getByLabel('开启专注完整性')).toBeEnabled();
  await page.getByLabel('开启专注完整性').uncheck();
  await expect(page.getByLabel('允许有效离开次数')).toHaveCount(0);
  await expect(page.getByLabel('离开阈值秒数')).toHaveCount(0);
  await expect(page.locator('.integrity-setting')).toHaveAttribute('aria-busy', 'false');
  await page.reload();
  await page.getByRole('button', { name: '设置' }).click();
  await openSecondarySetting(page,'普通任务');
  await expect(page.getByLabel('普通任务专注分钟')).toHaveValue('50');
  await expect(page.getByLabel('每轮休息分钟')).toHaveValue('10');
  await expect(page.getByLabel('开启专注完整性')).not.toBeChecked();
  await expect(page.getByLabel('允许有效离开次数')).toHaveCount(0);
  await page.getByLabel('开启专注完整性').check();
  await expect(page.getByLabel('允许有效离开次数')).toHaveValue('5');
  await expect(page.getByLabel('离开阈值秒数')).toHaveValue('3');
  await page.getByRole('button', { name: '统计' }).click();
  await expect(page.getByRole('heading', { name: '过去 26 周的投入' })).toBeVisible();
  await expect(page.locator('.focus-calendar-chart [data-date]')).toHaveCount(26 * 7);
  await expect(page.getByRole('tab')).toHaveCount(0);
  await page.screenshot({ path: testInfo.outputPath('focus-heatmap.png'), fullPage: true });
});

test('runs a configured multi-round focus and break plan', async ({ page }) => {
  await page.clock.install({ time: new Date('2026-07-23T08:00:00Z') });
  await page.goto('/');
  await submitProject(page);
  await page.getByRole('button', { name: '设置' }).click();
  await openSecondarySetting(page,'普通任务');
  await page.getByLabel('普通任务专注分钟').fill('1');
  await page.getByLabel('每轮休息分钟').fill('1');
  await page.getByRole('button', { name: '计时' }).click();
  await startFocus(page, 2);
  await page.clock.fastForward(61_000);
  await expect(page.getByRole('heading', { name: '这次工作推进到哪里？' })).toBeVisible();
  await page.getByRole('button', { name: '推进至 25%' }).click();
  await finishPaintedReportReceipt(page);
  await expect(page.locator('.focus-task-context strong').filter({ hasText: '休息中' })).toBeVisible();
  await page.clock.fastForward(61_000);
  await expect(page.getByRole('button', { name: '开始下一轮' })).toBeVisible();
});

test('edits project and subtasks before progress and persists their order', async ({ page }, testInfo) => {
  await createDefaultProject(page);
  await openTasks(page);

  await page.locator('.task-project-title h2').dblclick();
  await page.getByRole('textbox', { name: '任务名称', exact: true }).fill('发布方块钟');
  await page.getByRole('button', { name: '保存任务名称' }).click();
  await expect(page.getByRole('heading', { name: '发布方块钟' })).toBeVisible();

  await enableTaskEditing(page);
  await page.getByLabel('新增小任务').fill('整理验证结果');
  await page.getByRole('button', { name: '添加' }).click();
  await page.locator('.task-editor-row').filter({ hasText: '整理验证结果' }).dblclick();
  await page.getByRole('textbox', { name: '小任务名称', exact: true }).fill('发布检查');
  await page.getByRole('button', { name: '保存小任务名称' }).click();
  await page.getByLabel('长按拖动“发布检查”排序；使用方向键微调').press('ArrowUp');
  // Wait for the first reorder to commit before pressing again: consecutive
  // presses against the same render's subtask list can collapse into one move.
  await expect(page.locator('.task-editor-row strong')).toHaveText(['确定目标', '完成核心工作', '发布检查', '检查并收尾']);
  await page.getByLabel('长按拖动“发布检查”排序；使用方向键微调').press('ArrowUp');
  await expect(page.locator('.task-editor-row strong')).toHaveText([
    '确定目标',
    '发布检查',
    '完成核心工作',
    '检查并收尾',
  ]);

  await page.reload();
  await openTasks(page);
  await expect(page.getByRole('heading', { name: '发布方块钟' })).toBeVisible();
  await enableTaskEditing(page);
  await expect(page.locator('.task-editor-row strong')).toHaveText([
    '确定目标',
    '发布检查',
    '完成核心工作',
    '检查并收尾',
  ]);
  const addControl = page.getByLabel('新增小任务');
  await addControl.scrollIntoViewIfNeeded();
  const clearOfNavigation = await page.evaluate(() => {
    const control = document.querySelector('#new-subtask')!.getBoundingClientRect();
    const nav = document.querySelector('.bottom-nav')!.getBoundingClientRect();
    return innerWidth >= 700 ? control.left >= nav.right : control.bottom <= nav.top;
  });
  expect(clearOfNavigation).toBe(true);
  await page.screenshot({ path: testInfo.outputPath('task-management.png'), fullPage: true });
});

test('requires confirmation to delete a subtask and protects the final item', async ({ page }) => {
  await createDefaultProject(page);
  await openTasks(page);
  await enableTaskEditing(page);

  await openSubtaskEditor(page, '检查并收尾');
  await page.getByRole('button', { name: '删除“检查并收尾”' }).click();
  let dialog = page.getByRole('alertdialog', { name: '删除这个小任务？' });
  await expect(dialog).toBeVisible();
  await expect(dialog.getByRole('button', { name: '取消' })).toBeFocused();
  await dialog.getByRole('button', { name: '取消' }).click();
  await expect(page.getByRole('textbox', { name: '小任务名称', exact: true })).toHaveValue('检查并收尾');

  await page.getByRole('button', { name: '删除“检查并收尾”' }).click();
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await expect(page.getByRole('textbox', { name: '小任务名称', exact: true })).toHaveValue('检查并收尾');

  await confirmSubtaskDeletion(page, '检查并收尾');
  await expect(page.getByText('检查并收尾', { exact: true })).toBeHidden();
  await page.reload();
  await openTasks(page);
  await enableTaskEditing(page);
  await expect(page.getByText('检查并收尾', { exact: true })).toBeHidden();

  await confirmSubtaskDeletion(page, '完成核心工作');
  await openSubtaskEditor(page, '确定目标');
  const finalDelete = page.getByRole('button', { name: '删除“确定目标”' });
  await expect(finalDelete).toBeDisabled();
  await expect(finalDelete).toHaveAttribute('title', '至少保留一个小任务');
});

test('keeps zero progress editable and locks structure after positive progress', async ({ page }) => {
  await page.clock.install({ time: new Date('2026-07-23T08:00:00Z') });
  await createDefaultProject(page);

  await startFocus(page);
  await page.clock.fastForward(45 * 60 * 1000 + 1_000);
  await expect(page.getByRole('heading', { name: '这次工作推进到哪里？' })).toBeVisible();
  await page.getByRole('button', { name: '保持 0%' }).click();
  await finishPaintedReportReceipt(page);
  await openTasks(page);
  await enableTaskEditing(page);
  await expect(page.getByLabel('新增小任务')).toBeVisible();
  await expect(page.getByText('已有进度后不能增删，可继续改名和排序。')).toBeHidden();

  await page.getByRole('button', { name: '计时' }).click();
  await startFocus(page);
  await page.clock.fastForward(45 * 60 * 1000 + 1_000);
  await expect(page.getByRole('heading', { name: '这次工作推进到哪里？' })).toBeVisible();
  await page.getByRole('button', { name: '推进至 25%' }).click();
  await finishPaintedReportReceipt(page);
  await openTasks(page);
  await enableTaskEditing(page);

  await expect(page.getByText('已有进度后不能增删，可继续改名和排序。')).toBeVisible();
  await expect(page.getByLabel('新增小任务')).toBeHidden();
  await expect(page.getByRole('button', { name: /删除“/ })).toHaveCount(0);
  await page.locator('.task-editor-row').filter({ hasText: '完成核心工作' }).dblclick();
  await page.getByRole('textbox', { name: '小任务名称', exact: true }).fill('完成核心实现');
  await page.getByRole('button', { name: '保存小任务名称' }).click();
  await page.getByLabel('长按拖动“完成核心实现”排序；使用方向键微调').press('ArrowUp');
  await expect(page.locator('.task-editor-row strong')).toHaveText(['完成核心实现', '确定目标', '检查并收尾']);

  await page.reload();
  await openTasks(page);
  await enableTaskEditing(page);
  await expect(page.getByText('已有进度后不能增删，可继续改名和排序。')).toBeVisible();
  await expect(page.locator('.task-editor-row strong')).toHaveText(['完成核心实现', '确定目标', '检查并收尾']);
});

test('persists daily goal target changes and disabled state', async ({ page }, testInfo) => {
  await page.clock.install({ time: new Date('2026-07-23T08:00:00Z') });
  await createDefaultProject(page);
  await openTasks(page);

  let goal = await openDailyGoal(page);
  const goalTarget = goal.getByLabel('今日目标次数');
  await expect(goalTarget).toHaveValue('8');
  await expect(goal.getByRole('switch')).toHaveCount(0);
  await expect(goal.getByRole('button', { name: '保存' })).toHaveCount(0);
  await page.screenshot({ path: testInfo.outputPath('v13-daily-goal.png'), fullPage: true });
  for (let i = 0; i < 6; i++) { await goalTarget.press('ArrowLeft'); await expect(goalTarget).toBeEnabled(); }
  await expect(goal.getByLabel('今日目标次数')).toHaveValue('2');
  await goal.getByRole('button', { name: '关闭今日目标' }).click();
  const dailyGoalCard = page.getByRole('region', { name: '今日目标' });
  await expect(dailyGoalCard.getByRole('progressbar', { name: '今日 0 / 2 轮' })).toBeVisible();

  await page.reload();
  await openTasks(page);
  goal = await openDailyGoal(page);
  await expect(goal.getByRole('switch')).toHaveCount(0);
  await expect(goal.getByLabel('今日目标次数')).toHaveValue('2');
  await expect(goal.locator('#daily-goal-sheet-summary')).toHaveText('今日已完成 0 / 2 轮');

  for (let i = 0; i < 2; i++) { await goal.getByLabel('今日目标次数').press('ArrowRight'); await expect(goal.getByLabel('今日目标次数')).toBeEnabled(); }
  await goal.getByRole('button', { name: '关闭今日目标' }).click();
  await expect(dailyGoalCard.getByRole('progressbar', { name: '今日 0 / 4 轮' })).toBeVisible();
  goal = await openDailyGoal(page);
  await goal.getByLabel('今日目标次数').press('Home');
  await expect(goal.getByLabel('今日目标次数')).toBeEnabled();
  await expect(dailyGoalCard.locator('.daily-goal-tally')).toHaveText('0 轮目标未开启');

  await page.reload();
  await openTasks(page);
  goal = await openDailyGoal(page);
  await expect(goal.getByRole('switch')).toHaveCount(0);
  await expect(goal.getByLabel('今日目标次数')).toHaveValue('0');
  await expect(goal.locator('#daily-goal-sheet-summary')).toHaveText('今日已完成 0 轮');
  await goal.getByRole('button', { name: '关闭今日目标' }).click();
  await expect(dailyGoalCard.locator('.daily-goal-tally')).toHaveText('0 轮目标未开启');
});

test('renames an imported building blueprint without changing its stored snapshot', async ({ page }, testInfo) => {
  test.setTimeout(90_000);
  const sample = resolve(process.cwd(), '../../litematic/bd29cade-7000-42b7-adc1-0631ce512c30.litematic');
  test.skip(!existsSync(sample), 'The real Litematic compatibility fixture stays local.');
  await createDefaultProject(page);
  await page.getByRole('button', { name: '设置' }).click();
  await openBlueprintLibrary(page);
  await page.getByLabel('导入 .litematic').setInputFiles(sample);
  const importDialog = page.getByRole('dialog', {name:'蓝图预览',exact:true});
  const importPreview = importDialog.locator('.blueprint-preview');
  await expect(importPreview).toBeVisible();
  await expect(importPreview.getByRole('img', { name: /完整建筑预览，可拖动旋转/ })).toHaveAttribute('data-preview-blueprint-id', /.+/);
  await expect(importPreview.getByRole('button', { name: '重置预览视角' })).toBeVisible();
  await importPreview.screenshot({ path: testInfo.outputPath('v27-library-import-preview.png') });
  await importDialog.getByRole('button', {name:'关闭蓝图预览'}).click();
  await page.getByRole('button', { name: '深色', exact: true }).click();
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'dark');
  await page.getByLabel('导入 .litematic').setInputFiles(sample);
  await expect(importPreview).toBeVisible();
  const darkStyle = await importPreview.evaluate((preview) => {
    const card = preview.closest('.library-preview-dialog') as HTMLElement;
    const cardStyle = getComputedStyle(card);
    const previewStyle = getComputedStyle(preview);
    const hudTextStyle = getComputedStyle(preview.querySelector('.preview-hud span')!);
    const hudButtonStyle = getComputedStyle(preview.querySelector('.preview-hud button')!);
    const loading = document.createElement('div');
    loading.className = 'blueprint-loading';
    loading.textContent = '正在准备建筑预览...';
    Object.assign(loading.style, { position: 'absolute', inset: '0', zIndex: '6' });
    preview.append(loading);
    const loadingStyle = getComputedStyle(loading);
    const sheet = document.createElement('div');sheet.style.background='var(--sheet-glass-background)';document.body.append(sheet);
    const sheetBackground = getComputedStyle(sheet).backgroundColor;sheet.remove();
    const result = {
      sheetBackground,
      cardBackground: cardStyle.backgroundColor,
      cardBorder: cardStyle.borderTopColor,
      previewBackground: previewStyle.backgroundColor,
      previewBorder: previewStyle.borderTopColor,
      hudText: hudTextStyle.color,
      hudButton: hudButtonStyle.color,
      loadingBackground: loadingStyle.backgroundColor,
      loadingBorder: loadingStyle.borderTopColor,
      loadingText: loadingStyle.color,
    };
    loading.remove();
    return result;
  });
  expect(darkStyle).toEqual({
    sheetBackground: darkStyle.sheetBackground,
    cardBackground: darkStyle.sheetBackground,
    cardBorder: 'rgba(230, 239, 233, 0.16)',
    previewBackground: 'rgb(16, 25, 21)',
    previewBorder: 'rgb(64, 82, 71)',
    hudText: 'rgb(243, 250, 246)',
    hudButton: 'rgb(243, 250, 246)',
    loadingBackground: 'rgb(16, 25, 21)',
    loadingBorder: 'rgb(64, 82, 71)',
    loadingText: 'rgb(230, 239, 233)',
  });
  await importPreview.evaluate((preview) => {
    const loading = document.createElement('div');
    loading.className = 'blueprint-loading';
    loading.textContent = '正在准备建筑预览...';
    Object.assign(loading.style, { position: 'absolute', inset: '0', zIndex: '6' });
    preview.append(loading);
  });
  await importPreview.screenshot({ path: testInfo.outputPath('v27-library-import-preview-loading-dark.png') });
  await importPreview.locator('.blueprint-loading').evaluate(element => element.remove());
  await importDialog.screenshot({ path: testInfo.outputPath('v27-library-import-preview-dark.png') });
  const saveToLibrary = page.getByRole('button', { name: '保存到建筑蓝图库' });
  await expect(saveToLibrary).toBeVisible();
  // V19 regression: the confirm row must keep both buttons readable and evenly sized.
  const saveBox = await saveToLibrary.boundingBox();
  const cancelBox = await page.getByRole('button', { name: '取消', exact: true }).boundingBox();
  expect(saveBox).not.toBeNull();
  expect(cancelBox).not.toBeNull();
  expect(saveBox!.width).toBeGreaterThan(100);
  expect(saveBox!.height).toBeGreaterThanOrEqual(44);
  expect(cancelBox!.width).toBeGreaterThanOrEqual(88);
  expect(cancelBox!.width).toBeLessThanOrEqual(saveBox!.width + 2);
  expect(Math.abs(saveBox!.height - cancelBox!.height)).toBeLessThanOrEqual(4);
  await saveToLibrary.click();

  const imported = await openImportedBlueprints(page);
  const original = (await readPersistedDomainState(page)).state.buildingBlueprintResources[0];
  expect(original).toBeDefined();
  const rename = page.getByRole('button', { name: /重命名“/ }).first();
  await expect(rename).toBeVisible();
  await rename.click();
  const input = page.getByRole('textbox', { name: '蓝图名称', exact: true });
  await enterNativeCompositionWithoutReactChange(input, 'V13 阅读大厅');
  await page.getByRole('button', { name: '保存蓝图名称' }).click();
  await expect(imported.locator('.library-tiles strong')).toHaveText('V13 阅读大厅');
  const renamed = (await readPersistedDomainState(page)).state.buildingBlueprintResources[0];
  expect(renamed.id).toBe(original.id);
  expect(renamed.blueprint).toEqual(original.blueprint);
  await page.screenshot({ path: testInfo.outputPath('v13-blueprint-library.png'), fullPage: true });

  await page.reload();
  await page.getByRole('button', { name: '设置' }).click();
  await openImportedBlueprints(page);
  await expect(imported.locator('.library-tiles strong')).toHaveText('V13 阅读大厅');
  const restored = (await readPersistedDomainState(page)).state.buildingBlueprintResources[0];
  expect(restored.displayName).toBe('V13 阅读大厅');
  expect(restored.blueprint).toEqual(original.blueprint);

  // BL-01: the world speaks the library label, not the stored blueprint title.
  await page.getByRole('button', { name: '任务', exact: true }).click();
  await page.getByRole('button', { name: '新增任务' }).click();
  await page.getByRole('radio', { name: /V13 阅读大厅/ }).check();
  await page.getByLabel('大型任务').fill('标签世界');
  await submitProject(page);
  await page.getByRole('button', { name: '任务', exact: true }).click();
  await page.getByRole('button', { name: '查看建筑' }).first().click();
  await expect(page.locator('.building-memory-panel')).toContainText('V13 阅读大厅');
  await page.screenshot({ path: testInfo.outputPath('v19-blueprint-label-world.png'), fullPage: true });
});

test('exports, previews, imports, and restores a local backup', async ({ page }, testInfo) => {
  await createDefaultProject(page);
  await page.getByRole('button', { name: '设置' }).click();
  await openBackupActions(page);

  const downloadPromise = page.waitForEvent('download');
  await page.locator('.backup-manual').getByRole('button', { name: '导出', exact:true }).click();
  const download = await downloadPromise;
  const path = await download.path();
  if (!path) throw new Error('Expected local browser download path');
  await page.getByLabel('选择备份 JSON 文件').setInputFiles(path);
  await expect(page.getByRole('heading', { name: '导入预览' })).toBeVisible();
  await expect(page.getByText(/当前：我的第一座工坊/)).toBeVisible();
  await page.screenshot({ path: testInfo.outputPath('backup-preview.png'), fullPage: true });
  await page.getByRole('button', { name: '确认替换本地数据' }).click();
  await expect(page.getByText('导入完成，已创建回滚备份。')).toBeVisible();
  await page.locator('.backup-rollback-history>summary').click();
  await expect(page.getByText('导入前备份')).toBeVisible();

  await page.locator('.rollback-list').getByRole('button', { name: '恢复', exact: true }).first().click();
  const dialog = page.getByRole('alertdialog', { name: '恢复这份备份？' });
  await expect(dialog).toBeVisible();
  await dialog.getByRole('button', { name: '恢复备份' }).click();
  await expect(page.getByText('已恢复备份，并创建恢复前回滚点。')).toBeVisible();
});

test('keeps large-project deletion unavailable during an immersive active focus', async ({ page }) => {
  await createDefaultProject(page);
  await startFocus(page);
  await expect(page.locator('.app-shell')).toHaveClass(/focus-immersive/);
  await expect(page.getByRole('navigation', { name: '主导航' })).toHaveCount(0);
  await expect(page.getByRole('button', { name: '删除当前任务' })).toHaveCount(0);
  await interruptFocus(page);
  await openTasks(page);
  await openTaskEditor(page);
  const deleteProject = page.getByRole('button', { name: '删除当前任务' });
  await expect(deleteProject).toBeEnabled();
});

test('leaves immersive UI after lifecycle reconciliation interrupts focus', async ({ page }) => {
  await createDefaultProject(page);
  await page.getByRole('button', { name: '设置' }).click();
  await page.getByLabel('开启专注完整性').check();
  await openSecondarySetting(page,'保护规则与计划日');
  await page.getByLabel('允许有效离开次数').fill('1');
  await page.getByLabel('允许有效离开次数').blur();
  await page.getByRole('button', { name: '计时' }).click();
  await startFocus(page);
  await expect(page.locator('.app-shell')).toHaveClass(/focus-immersive/);

  await page.evaluate(() => {
    Object.defineProperty(document, 'hidden', { configurable: true, value: true });
    Object.defineProperty(document, 'visibilityState', { configurable: true, value: 'hidden' });
    document.dispatchEvent(new Event('visibilitychange'));
  });
  await page.waitForTimeout(3_200);
  await page.evaluate(() => {
    Object.defineProperty(document, 'hidden', { configurable: true, value: false });
    Object.defineProperty(document, 'visibilityState', { configurable: true, value: 'visible' });
    document.dispatchEvent(new Event('visibilitychange'));
  });

  await expect(page.locator('.app-shell')).not.toHaveClass(/focus-immersive/);
  await expect(page.getByRole('navigation', { name: '主导航' })).toBeVisible();
  await expect(page.getByText('本轮专注因达到离开应用次数上限而结束。')).toBeVisible();
});

test('deletes a completed-idle project with rollback and restores it from settings', async ({ page }) => {
  await createDefaultProject(page);
  await openTasks(page);
  await openTaskEditor(page);
  await page.getByRole('button', { name: '删除当前任务' }).click();
  const dialog = page.getByRole('alertdialog', { name: '删除这项任务？' });
  await expect(dialog).toBeVisible();
  await dialog.getByRole('button', { name: '删除任务' }).click();
  await expect(page.locator('.setup')).toHaveCount(0);
  await expect(page.getByRole('navigation', { name: '主导航' })).toBeVisible();

  await page.getByRole('button', { name: '设置' }).click();
  await expect(page.getByRole('heading', { name: '设置' })).toBeVisible();
  await openRollbackBackups(page);
  await expect(page.getByText('删除任务前备份')).toBeVisible();
  await page.locator('.rollback-list li').filter({ hasText: '删除任务前备份' })
    .getByRole('button', { name: '恢复', exact: true }).click();
  await page.getByRole('alertdialog', { name: '恢复这份备份？' }).getByRole('button', { name: '恢复备份' }).click();
  await page.getByRole('button', { name: '任务', exact: true }).click();
  await expect(page.getByRole('heading', { name: '我的第一座工坊' })).toBeVisible();
});
