# Pulpogato artwork

[Pulpogato.svg](Pulpogato.svg) is the editable vector source for approximating the four original PNG variants.
It combines editable vector paths with procedural SVG paint relief, with no embedded or linked raster images.
The larger brush marks are traced from the original PNGs into colored paths.
The finest grain is synthesized mathematically, so its placement differs from the PNGs.
The original PNGs are retained unchanged.

Open the SVG in Inkscape and use **Layers and Objects** to control visibility.
The layer structure is:

- **Background** (`background`)
  - **Background colors** (`background-colors`)
    - **Flat color facets** (`background-facets`)
    - **Paint texture** (`background-texture`)
  - **Background outlines** (`background-lines`)
- **Cat** (`cat`)
  - **Cat colors** (`cat-colors`)
    - **Flat color facets** (`cat-facets`)
    - **Paint texture** (`cat-texture`)
  - **Cat outlines** (`cat-lines`)

Keep **Cat**, **Cat colors**, and **Background colors** enabled.
Toggle the other layers using this table:

| PNG variant                    | Background | Background outlines | Cat outlines |
|--------------------------------|------------|---------------------|--------------|
| `Pulpogato.png`                | Show       | Show                | Show         |
| `Pulpogato-no-lines.png`       | Show       | Hide                | Hide         |
| `Pulpogato-no-bg.png`          | Hide       | Either              | Show         |
| `Pulpogato-no-lines-no-bg.png` | Hide       | Either              | Hide         |

Hiding the Background parent also hides both of its child layers.
The no-lines variants have transparent gaps where outlines were removed, matching the structure of the original PNGs.
Eye pupils and dark-colored facets remain part of the Cat colors layer.

Export the **Page** as a PNG at **1024 × 1024** with a transparent page background.
Use a separate output directory to preserve the original PNGs.
The SVG opens with all layers visible, corresponding to `Pulpogato.png`.

## Editing the texture

Hide both Paint texture layers to restore the earlier flat vector artwork.
Each texture layer contains source-traced color patches that can be edited as individual paths, plus the shared `paint-relief` SVG filter.
Reducing a texture layer's opacity blends it with the flat facets underneath.
Removing its `filter="url(#paint-relief)"` attribute disables only the procedural grain, retaining the larger brush marks.
The texture uses 2,774 paths instead of the earlier detailed trace's 99,647 paths.
This brings the SVG from 13.95 MB to 2.20 MB, a reduction of approximately 84% before compression.
Select or hide the texture layers as groups when editing the larger shapes.

## Compact paint relief

Tracing every tiny paint fleck produces many small paths, so it is expensive even when the colors look similar.
The compact version instead separates larger source-derived color variation from fine surface relief.
A Gaussian prefilter with radius 0.3 pixels suppresses some grain before tracing the larger marks.
The SVG then generates a repeatable height field with three octaves of fractal noise, conceptually `h(x,y) = sum(2^-k * N(2^k*f*x, 2^k*f*y))` for `k = 0, 1, 2`.
Here `N` is gradient noise, `f = 0.5`, and the fixed seed is `17`.

Diffuse lighting converts height-field slopes into a light-and-shadow pattern using the Lambertian relation `L = max(0, n dot light)`.
The surface normal follows the height gradient, conceptually `n = normalize(-s*dh/dx, -s*dh/dy, 1)`.
The filter uses relief strength `s = 0.6`, light azimuth 225 degrees, and elevation 60 degrees.
Color is modulated as `C_out = C * (L + 0.1545)`, then clipped to the source alpha.
The ambient term was fitted by least squares against the PNG's opaque cat interiors to reduce brightness drift.
These few filter parameters replace most of the individually traced fine marks.

This is a visual approximation of paint grain, so it sacrifices exact fine-detail correspondence for size.
The source-derived shapes remain editable, while the procedural grain is controlled through filter parameters.
SVG renderers evaluate filters during rendering, and fine grain can vary slightly between renderers or export resolutions.

## Measuring the match

Texture was compared at the original 1024 × 1024 resolution using luminance `Y = 0.2126 R + 0.7152 G + 0.0722 B`.
Subtracting a Gaussian-blurred copy with radius 2 pixels isolates fine detail: `H = Y - GaussianBlur(Y, 2)`.
The RMS amplitude `sqrt(mean(H²))` measures texture strength, while the Pearson correlation between the original and rendered `H` measures whether the detail occurs in the same places.
RGB error is `sqrt(mean((rendered - original)²))`, across all three color channels.

The following measurements use opaque interior pixels of `Pulpogato-no-lines-no-bg.png`, excluding pixels within four pixels of transparency so the outline does not dominate the comparison.
All intensity values use the 0–255 scale.

| Measurement | Original PNG | Flat SVG | Earlier detailed SVG | Compact SVG |
| --- | ---: | ---: | ---: | ---: |
| Fine-detail RMS amplitude | 15.38 | 3.78 | 10.48 | 7.40 |
| Fine-detail correlation with original | 1.000 | 0.197 | 0.694 | 0.325 |
| RGB RMS error | 0.00 | 18.09 | 11.49 | 15.96 |

The detailed trace has better pixel correspondence, while the compact SVG keeps a painted appearance with much less geometry.
These measurements describe similarity at the source resolution; they do not imply recovery of detail beyond the PNGs.

The compact texture traces use VTracer 1.0.0 with `filter_speckle=8`, `color_precision=5`, `layer_difference=20`, `corner_threshold=70`, `length_threshold=4`, and `path_precision=1`.
All four variants were rendered and checked at 1024 × 1024, including transparent backgrounds.
Hiding both texture layers was also checked to reproduce the previous SVG rendering exactly.
