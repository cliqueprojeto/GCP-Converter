// Gera as camadas do ícone adaptativo Android (fundo, frente e monocromático) a partir de assets/android/*.svg.
// Uso: node scripts/render-android-icon.js [pasta de prévia]
const path = require('path');
const fs = require('fs');
const root = path.join(__dirname, '..');
const res = path.join(root, 'android/app/src/main/res/drawable-xxxhdpi');
(async () => {
  let playwright;
  try { playwright = require('playwright'); } catch { playwright = require(path.join(require('child_process').execFileSync('npm', ['root', '-g']).toString().trim(), 'playwright')); }
  const browser = await playwright.chromium.launch();
  const page = await browser.newPage({ deviceScaleFactor: 1 });
  fs.mkdirSync(res, { recursive: true });
  const render = async (svg, out, size) => {
    const data = fs.readFileSync(path.join(root, 'assets/android', svg), 'utf8');
    await page.setViewportSize({ width: size, height: size });
    await page.setContent(`<html><body style="margin:0;background:transparent"><img src="data:image/svg+xml;base64,${Buffer.from(data).toString('base64')}" width="${size}" height="${size}" style="display:block"></body></html>`);
    await page.waitForTimeout(60);
    await page.screenshot({ path: out, omitBackground: true, clip: { x: 0, y: 0, width: size, height: size } });
  };
  // 108 dp × 4 (xxxhdpi) = 432 px
  for (const layer of ['background', 'foreground', 'monochrome']) await render(`ic_launcher_${layer}.svg`, path.join(res, `ic_launcher_${layer}.png`), 432);
  const preview = process.argv[2];
  if (preview) {
    const b64 = (f) => fs.readFileSync(path.join(res, f)).toString('base64');
    await page.setViewportSize({ width: 820, height: 200 });
    const tile = (radius) => `<div style="width:160px;height:160px;border-radius:${radius};overflow:hidden;position:relative;display:inline-block;margin:20px"><img src="data:image/png;base64,${b64('ic_launcher_background.png')}" style="position:absolute;inset:-25%;width:150%;height:150%"><img src="data:image/png;base64,${b64('ic_launcher_foreground.png')}" style="position:absolute;inset:-25%;width:150%;height:150%"></div>`;
    await page.setContent(`<html><body style="margin:0;background:#3b3355">${tile('50%')}${tile('36%')}${tile('50% 50% 50% 12%')}${tile('12%')}</body></html>`);
    await page.screenshot({ path: preview });
  }
  await browser.close();
  console.log('ok');
})();
