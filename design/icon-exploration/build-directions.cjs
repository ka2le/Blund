// Editable vector studies based on the user's supplied overview.html.
// Usage: NODE_PATH=<directory containing sharp> node build-directions.cjs
const fs = require('node:fs');
const path = require('node:path');
const sharp = require('sharp');

const palettes = {
  Midnight: { top: '#141B3A', bottom: '#0B1027', moon: '#F1E4C8', play: '#8996D8', overlap: '#CFCAE1' },
  Dusk: { top: '#2A2140', bottom: '#17121F', moon: '#F4C6A0', play: '#A59ACD', overlap: '#E7CBDC' },
  'Deep Sea': { top: '#11303A', bottom: '#08171D', moon: '#C7E8DF', play: '#5D9CA6', overlap: '#E5F2D8' },
  Mist: { top: '#F3F2EE', bottom: '#E4E3DD', moon: '#1E2440', play: '#939CC4', overlap: '#59628C' },
};

const crescent = (cx, cy, r, cutX, cutY, cutR, id = 'crescent') => `
  <mask id="${id}" maskUnits="userSpaceOnUse" x="0" y="0" width="512" height="512">
    <rect width="512" height="512" fill="white"/>
    <circle cx="${cutX}" cy="${cutY}" r="${cutR}" fill="black"/>
  </mask>
  <circle cx="${cx}" cy="${cy}" r="${r}" fill="@moon" mask="url(#${id})"/>`;
const stroke = 'fill="none" stroke="@moon" stroke-linecap="round" stroke-linejoin="round"';
const largePlay = 'M184 124 Q170 116 170 134 V378 Q170 396 186 387 L396 266 Q412 256 396 246 Z';
const families = [
  { name: 'Moon + play', source: 'E2-moon-holds-play.svg', designs: [
    { id: 'M1', name: 'Quiet overlay', note: 'Large moon · translucent play', artwork: `${crescent(246, 254, 151, 305, 207, 127)}
      <path d="M231 183 Q220 177 220 191 V327 Q220 341 232 334 L350 266 Q363 258 350 250 Z" fill="@play" opacity=".32" data-play-overlay="true"/>` },
    { id: 'M2', name: 'Moonlit glass', note: 'Broad crescent · oversized overlay', artwork: `${crescent(252, 252, 151, 318, 187, 124)}
      <path d="M199 163 Q187 156 187 172 V352 Q187 368 201 360 L366 270 Q381 262 366 254 Z" fill="@play" opacity=".24" data-play-overlay="true"/>` },
    { id: 'M3', name: 'Soft outline', note: 'Large moon · faint play outline', artwork: `${crescent(249, 254, 151, 310, 202, 129)}
      <path d="M224 191 Q218 187 218 197 V325 Q218 335 227 330 L341 266 Q350 260 341 254 Z" fill="none" stroke="@play" stroke-width="11" stroke-linejoin="round" opacity=".44" data-play-overlay="true"/>` },
  ]},
  { name: 'Closed eye', source: 'D1-closed-eye.svg', designs: [
    { id: 'R1', name: 'Gentle lashes', note: 'Continuous lid · three attached lashes', artwork: `
      <path d="M118 212 C184 306 328 306 394 212" ${stroke} stroke-width="21"/>
      <path d="M183 267 L168 299 M256 282.5 V319 M329 267 L344 299" ${stroke} stroke-width="17"/>` },
    { id: 'R2', name: 'Heavy eyelid', note: 'Soft silhouette · short lashes', artwork: `
      <path d="M119 203 C188 267 324 267 393 203 C349 311 163 311 119 203 Z" fill="@moon"/>
      <path d="M177 269 L165 293 M256 284 V312 M335 269 L347 293" ${stroke} stroke-width="15"/>` },
    { id: 'R3', name: 'Almost asleep', note: 'Shallow lid · two outer lashes', artwork: `
      <path d="M116 227 C193 294 319 294 396 227" ${stroke} stroke-width="23"/>
      <path d="M171 262 L155 290 M341 262 L357 290" ${stroke} stroke-width="17"/>` },
  ]},
  { name: 'Setting moon', source: 'A2-setting-moon.svg', designs: [
    { id: 'S1', name: 'Still reflection', note: 'Level horizon · centered reflections', artwork: `
      <path d="M120 244 A136 136 0 0 1 392 244 Z" fill="@moon"/>
      <path d="M128 277 H384" ${stroke} stroke-width="17"/>
      <path d="M152 316 H360" ${stroke} stroke-width="16" opacity=".78"/>
      <path d="M188 353 H324" ${stroke} stroke-width="14" opacity=".56"/>
      <path d="M230 388 H282" ${stroke} stroke-width="12" opacity=".36"/>` },
    { id: 'S2', name: 'Aligned tide', note: 'Parallel waves · shared curvature', artwork: `
      <path d="M121 239 A135 135 0 0 1 391 239 C346 225 301 225 256 239 C211 253 166 253 121 239 Z" fill="@moon"/>
      <path d="M126 279 C169.3 292.5 212.7 292.5 256 279 C299.3 265.5 342.7 265.5 386 279" ${stroke} stroke-width="17"/>
      <path d="M151 318 C186 328.9 221 328.9 256 318 C291 307.1 326 307.1 361 318" ${stroke} stroke-width="16" opacity=".76"/>
      <path d="M190 356 C212 362.9 234 362.9 256 356 C278 349.1 300 349.1 322 356" ${stroke} stroke-width="14" opacity=".52"/>` },
    { id: 'S3', name: 'Tidal disc', note: 'One moon silhouette · quiet cut lines', artwork: `
      <clipPath id="disc"><circle cx="256" cy="252" r="143"/></clipPath>
      <g clip-path="url(#disc)" fill="@moon">
        <path d="M105 100 H407 V248 C357 233 306 233 256 248 C206 263 155 263 105 248 Z"/>
        <path d="M105 271 C155 286 206 286 256 271 C306 256 357 256 407 271 V290 C357 275 306 275 256 290 C206 305 155 305 105 290 Z" opacity=".83"/>
        <path d="M105 313 C155 328 206 328 256 313 C306 298 357 298 407 313 V332 C357 317 306 317 256 332 C206 347 155 347 105 332 Z" opacity=".62"/>
        <path d="M105 355 C155 370 206 370 256 355 C306 340 357 340 407 355 V374 C357 359 306 359 256 374 C206 389 155 389 105 374 Z" opacity=".41"/>
      </g>` },
  ]},
  { name: 'Play + moon', source: 'E1-crescent-play.svg', designs: [
    { id: 'P1', name: 'Deep moon cut', note: 'Large play · generous crescent cutout', artwork: `
      <mask id="cut" maskUnits="userSpaceOnUse" x="0" y="0" width="512" height="512">
        <rect width="512" height="512" fill="white"/>
        <circle cx="254" cy="260" r="68" fill="black"/>
        <circle cx="286" cy="231" r="60" fill="white"/>
      </mask>
      <path d="${largePlay}" fill="@moon" mask="url(#cut)"/>` },
    { id: 'P2', name: 'Moon crossing', note: 'Crescent + play · third overlap color', artwork: `
      <mask id="moonShape" maskUnits="userSpaceOnUse" x="0" y="0" width="512" height="512">
        <rect width="512" height="512" fill="black"/>
        <circle cx="226" cy="250" r="136" fill="white"/>
        <circle cx="277" cy="212" r="110" fill="black"/>
      </mask>
      <rect width="512" height="512" fill="@moon" mask="url(#moonShape)"/>
      <path id="triangle" d="M230 167 Q219 160 219 174 V356 Q219 370 232 363 L389 272 Q403 264 389 256 Z" fill="@play"/>
      <clipPath id="triangleClip"><path d="M230 167 Q219 160 219 174 V356 Q219 370 232 363 L389 272 Q403 264 389 256 Z"/></clipPath>
      <rect width="512" height="512" fill="@overlap" mask="url(#moonShape)" clip-path="url(#triangleClip)"/>` },
    { id: 'P3', name: 'Shared light', note: 'Wide overlap · distinct shared crescent', artwork: `
      <path id="playShape" d="M153 135 Q140 127 140 143 V371 Q140 389 155 380 L350 268 Q366 258 350 248 Z" fill="@play"/>
      <mask id="moonShape" maskUnits="userSpaceOnUse" x="0" y="0" width="512" height="512">
        <rect width="512" height="512" fill="black"/>
        <circle cx="291" cy="251" r="126" fill="white"/>
        <circle cx="341" cy="211" r="104" fill="black"/>
      </mask>
      <rect width="512" height="512" fill="@moon" mask="url(#moonShape)"/>
      <clipPath id="playClip"><path d="M153 135 Q140 127 140 143 V371 Q140 389 155 380 L350 268 Q366 258 350 248 Z"/></clipPath>
      <rect width="512" height="512" fill="@overlap" mask="url(#moonShape)" clip-path="url(#playClip)"/>` },
  ]},
];

function svg(artwork, palette, shape = 'Rounded') {
  const p = palettes[palette];
  const fill = artwork.replace(/@(moon|play|overlap)/g, (_, key) => p[key]);
  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 512" width="512" height="512">
  <defs><linearGradient id="bg" x2="0" y2="1"><stop stop-color="${p.top}"/><stop offset="1" stop-color="${p.bottom}"/></linearGradient></defs>
  <rect width="512" height="512" rx="${shape === 'Circle' ? 256 : 116}" fill="url(#bg)"/>
  ${fill}
</svg>`;
}

async function main() {
  const out = path.join(__dirname, 'round-2');
  fs.mkdirSync(out, { recursive: true });
  const all = families.flatMap(f => f.designs);
  for (const palette of Object.keys(palettes)) {
    const dir = path.join(out, palette.toLowerCase().replace(' ', '-'));
    fs.mkdirSync(dir, { recursive: true });
    for (const d of all) {
      const artwork = svg(d.artwork, palette);
      fs.writeFileSync(path.join(dir, `${d.id}.svg`), artwork);
      if (palette === 'Midnight') await sharp(Buffer.from(artwork)).resize(512).png().toFile(path.join(dir, `${d.id}.png`));
    }
  }
  const layers = [];
  for (let row = 0; row < families.length; row++) {
    const family = families[row];
    const y = 32 + row * 322;
    layers.push({ input: Buffer.from(`<svg width="820" height="32"><text x="0" y="22" font-family="Segoe UI" font-size="20" fill="#e8e4dc">${family.name.replaceAll('+', '+')}</text></svg>`), left: 30, top: y });
    for (let col = 0; col < family.designs.length; col++) {
      const d = family.designs[col];
      const x = 30 + col * 280;
      layers.push({ input: await sharp(Buffer.from(svg(d.artwork, 'Midnight'))).resize(216).png().toBuffer(), left: x, top: y + 44 });
      layers.push({ input: Buffer.from(`<svg width="260" height="32"><text x="0" y="22" font-family="Segoe UI" font-size="16" fill="#e8e4dc">${d.id} · ${d.name}</text></svg>`), left: x, top: y + 265 });
    }
  }
  await sharp({ create: { width: 870, height: 1330, channels: 4, background: '#0c0e17' } }).composite(layers).png().toFile(path.join(out, 'directions.png'));
  const references = {};
  for (const f of families) references[f.source] = fs.readFileSync(path.join(__dirname, 'reference', f.source), 'utf8');
  const catalog = { palettes, families, references };
  fs.writeFileSync(path.join(out, 'catalog.json'), JSON.stringify(catalog, null, 2));
  if (process.argv[2]) {
    const template = fs.readFileSync(path.join(__dirname, 'preview.template.html'), 'utf8');
    const fragment = template.replace('__DRIFT_ICON_DATA__', JSON.stringify(catalog).replace(/</g, '\\u003c'));
    fs.writeFileSync(process.argv[2], fragment);
  }
  console.log(`Created ${all.length} designs in ${Object.keys(palettes).length} palettes and a comparison sheet.`);
}
main().catch(error => { console.error(error); process.exitCode = 1; });
