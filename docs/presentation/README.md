# Plate Detector — gate access system (presentation)

A 13-slide deck about the project: what already works, the four parts of the system
(gate app, data collection, review, training), the roadmap to a gate product, the
hardware box, and other uses of the same core.

Open `index.html` in a browser to see every slide in order. Slides are 1920×1080 and
scale to the window. Speaker notes are in each slide's `<aside>` (hidden in the page).

## Files

- `index.html` — all slides on one page, ready to open locally.
- `slides/*.html` — one `<section>` per slide (source), in the order listed in `deck.json`.
- `deck.css` — shared styles. Fonts: Space Grotesk and Inter, loaded from Google Fonts.
- `assets/` — photos used by the cover, "Already built and working" and the review slide.

The editable original is a Claude Slides artifact; this folder is a copy of it.

## Photo credits

- White Mazda 3, front view: photo by Janosch Jost on Unsplash (Unsplash License).
  Staged for the deck: the Ukrainian number plate was added; `review-no-plate.jpg` is
  the original photo without it.
- Car with a "CAFÉ SỮA ĐÁ" sticker (`review-sticker.jpg`): Pexels photo no. 28425837
  (Pexels License).

The detection boxes, scores and app overlays on the photos are illustrations, not
real model output.
