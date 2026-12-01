# Drift icon exploration

Round 2 develops the four directions requested from the supplied `overview.html`.

| Family | Variations |
| --- | --- |
| Moon + play | M1 Quiet overlay, M2 Moonlit glass, M3 Soft outline |
| Closed eye | R1 Gentle lashes, R2 Heavy eyelid, R3 Almost asleep |
| Setting moon | S1 Still reflection, S2 Aligned tide, S3 Tidal disc |
| Play + moon | P1 Deep moon cut, P2 Moon crossing, P3 Shared light |

`reference/` preserves all 15 supplied SVGs and the original overview. `round-2/` contains the comparison sheet, a catalog, and 48 editable SVGs: each of the 12 variations in Midnight, Dusk, Deep Sea, and Mist. Midnight also has 512 px PNG previews.

These are archived design studies. The app now uses **G1-eye-fanned-lashes** from the user's separate `overview-round-2.html`, preserved in `../G1-eye-fanned-lashes.svg`. Circle previews here are comparisons of the artwork's silhouette, not exported adaptive-icon layers.

M1–M3 use deliberately faint play marks. P2–P3 use separate moon, play, and intersection colors. R1–R3 join the lashes to the actual eyelid curve. S1 uses level reflections; S2 uses coordinated waves; S3 clips parallel bands to a circular silhouette.

Edit vector geometry and palette colors in `build-directions.cjs`; the reference artwork is never rewritten. Run the script with Node and `sharp` available through `NODE_PATH`. An optional first argument writes an inline preview fragment from `preview.template.html`:

```powershell
node design/icon-exploration/build-directions.cjs <absolute-preview-fragment-path>
```

The inline preview includes the four families, original references, and 48/32/24 px samples. Host design controls change palette, rounded/circle shape, and moon-play overlay visibility. The standalone `round-2/preview.html` is a local review copy; host-only refinement actions are hidden when unavailable.

Validation: all SVGs parsed and rasterized; the contact sheet and small-size sheet inspected; inline JavaScript checked for syntax. Browser layout validation was unavailable because the browser rejected local-file URLs.
