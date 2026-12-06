/** Only current summary fields are checked; historical failure logs stay intact. */
export function currentDocumentProblems({ version, product, todo, delivery = '' }) {
  const problems = [];
  const todoCurrent = todo.match(/^正式版本：\[v([\d.]+)\s*\/\s*(\d+)\]/m);
  const productCurrent = product.match(/^正式版本：v([\d.]+)，versionCode (\d+)。/m);
  if (!todoCurrent || !productCurrent || todoCurrent[1] !== productCurrent[1] || todoCurrent[2] !== productCurrent[2]) {
    problems.push('BLOCKCOLC.md and docs/TODO.md must agree on the formal release');
  }
  if (version) {
    const expectedName = String(version.versionName);
    const expectedCode = String(version.versionCode);
    if (!productCurrent || productCurrent[1] !== expectedName || productCurrent[2] !== expectedCode) {
      problems.push(`BLOCKCOLC.md must match version.json (${expectedName} / ${expectedCode})`);
    }
    if (!todoCurrent || todoCurrent[1] !== expectedName || todoCurrent[2] !== expectedCode) {
      problems.push(`docs/TODO.md must match version.json (${expectedName} / ${expectedCode})`);
    }
  }
  if (productCurrent && !product.includes(`[发布记录](docs/releases/v${productCurrent[1]}.md)`)) {
    problems.push('Product release link does not match the formal release');
  }
  if (delivery) {
    const completedSections = delivery
      .split(/^## /m)
      .filter(section => /^(两个包|发布与关闭)\s/m.test(section));
    if (completedSections.some(section => /待生成|尚未创建 .*Release|待完整门禁/.test(section))) {
      problems.push('Released delivery summary still contains pending publication placeholders');
    }
  }
  return problems;
}
