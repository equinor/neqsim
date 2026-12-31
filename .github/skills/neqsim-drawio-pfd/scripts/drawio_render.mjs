// Render every page of a .drawio file to PNG with the real draw.io viewer in headless Chrome.
//
// Usage:
//   node drawio_render.mjs <file.drawio> <out_dir> --viewer <viewer-static.min.js> [--chrome <chrome executable>]
//
// Requirements: Node 18+, `npm i puppeteer-core`, a Chrome/Chromium executable, and draw.io's
// `neqsim-process/src/main/webapp/js/viewer-static.min.js` (from https://github.com/jgraph/drawio). This is the authoritative check of
// how draw.io itself draws the stencils, routes the lines and wraps the text; drawio_preview.py is only an
// approximation.
import fs from 'node:fs';
import path from 'node:path';
import puppeteer from 'puppeteer-core';

const args = process.argv.slice(2);
const opt = (name, fallback) => {
  const i = args.indexOf(name);
  return i >= 0 ? args[i + 1] : fallback;
};
const valued = new Set(['--viewer', '--chrome']);
const [file, outDir] = args.filter((a, i) => !a.startsWith('--') && !(i > 0 && valued.has(args[i - 1])));
const viewer = opt('--viewer', process.env.DRAWIO_VIEWER);
const chrome = opt('--chrome', process.env.CHROME_PATH || '/usr/bin/google-chrome');
if (!file || !outDir || !viewer) {
  console.error('usage: node drawio_render.mjs <file.drawio> <out_dir> --viewer <viewer-static.min.js> [--chrome path]');
  process.exit(2);
}
fs.mkdirSync(outDir, { recursive: true });
const xml = fs.readFileSync(file, 'utf8');
const pages = (xml.match(/<diagram /g) || []).length;
const browserArgs = ['--disable-gpu', '--allow-file-access-from-files'];
if (args.includes('--no-sandbox')) {
  // Only for throw-away CI containers that run as root; never use on a workstation.
  browserArgs.push('--no-sandbox');
}
const browser = await puppeteer.launch({ executablePath: chrome, headless: true, args: browserArgs });
const page = await browser.newPage();
await page.setViewport({ width: 3400, height: 2400, deviceScaleFactor: 1 });
const errors = [];
page.on('pageerror', (e) => errors.push(String(e)));
for (let p = 0; p < pages; p++) {
  const config = { xml, page: p, nav: false, toolbar: '', resize: false, border: 0, 'auto-fit': false };
  const html = `<!DOCTYPE html><html><head><meta charset="utf-8"></head><body style="margin:0;background:#fff">
    <div id="g" class="mxgraph" style="background:#fff"></div>
    <script>window.DRAWIO_CONFIG = {};</script>
    <script src="file://${path.resolve(viewer)}"></script>
    <script>
      var el = document.getElementById('g');
      el.setAttribute('data-mxgraph', JSON.stringify(${JSON.stringify(config)}));
      GraphViewer.processElements();
    </script></body></html>`;
  const tmp = path.join(outDir, `.render_${p}.html`);
  fs.writeFileSync(tmp, html);
  await page.goto('file://' + path.resolve(tmp), { waitUntil: 'load' });
  await page.waitForSelector('#g svg', { timeout: 30000 });
  await new Promise((r) => setTimeout(r, 500));
  const el = await page.$('#g svg');
  const out = path.join(outDir, `${path.basename(file, '.drawio')}_drawio_p${String(p + 1).padStart(2, '0')}.png`);
  await el.screenshot({ path: out });
  fs.unlinkSync(tmp);
  console.log(out);
}
await browser.close();
if (errors.length) {
  console.error('page errors:\n' + errors.join('\n'));
  process.exit(1);
}
