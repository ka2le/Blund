// Preserve the supplied SVG artwork as editable references.
const fs = require('node:fs');
const path = require('node:path');
const source = process.argv[2];
if (!source) throw new Error('Usage: node extract-reference.cjs <overview.html>');
const html = fs.readFileSync(source, 'utf8');
const out = path.join(__dirname, 'reference');
fs.mkdirSync(out, { recursive: true });
const icons = [...html.matchAll(/<img src="data:image\/svg\+xml;base64,([^"]+)" alt="([^"]+)"/g)];
for (const [, data, name] of icons) {
  if (!/^[A-E][1-3]-[a-z-]+\.svg$/.test(name)) throw new Error('Unexpected reference filename');
  fs.writeFileSync(path.join(out, name), Buffer.from(data, 'base64'));
}
fs.copyFileSync(source, path.join(out, 'overview.html'));
console.log(`Preserved ${icons.length} editable reference icons.`);
