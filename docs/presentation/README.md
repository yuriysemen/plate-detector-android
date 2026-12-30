# Plate Detector — gate access system (presentation)

**Watch it online:** https://yuriysemen.github.io/plate-detector-android/presentation/

A 22-slide deck about the gate access system: a live demo at a real garage, the camera box
and controller box, how the two apps work, the app on Google Play, and the learning loop
behind the model (collect, server, review, retrain, deliver).

The same deck is also in [`../gate-access-system.pdf`](../gate-access-system.pdf) and
[`../gate-access-system.pptx`](../gate-access-system.pptx).

## Using the page

- **← / →**, Space, or click the right / left part of a slide: next / previous slide.
- **G**: all slides as a grid; click one to open it. **N**: speaker notes. **F**: full screen.
- Each slide has its own link: `…/presentation/#5` opens slide 5.
- On a phone, swipe left or right.

Slides are 1920×1080 and scale to the window. Speaker notes are in each slide's `<aside>`.

## Files

- `index.html`: the whole deck on one page, served by GitHub Pages from `docs/`.
  It also opens locally (the demo video autoplays muted).
- `slides/*.html`: one `<section>` per slide (source), in the order listed in `deck.json`.
- `deck.css`: shared styles. Fonts: Space Grotesk and Inter, loaded from Google Fonts.
- `assets/`: photos, screenshots and the demo video used by the slides.

The editable original is a Claude Slides artifact; this folder is a copy of it. After
changing the deck, export it again here and to the PDF / PowerPoint files so all three match.

## Photo credits

- White Mazda 3, front view: photo by Janosch Jost on Unsplash (Unsplash License).
  Staged for the deck: the Ukrainian number plate was added; `review-no-plate.jpg` is
  the original photo without it.

The detection boxes, scores and app overlays on the stock photos are illustrations, not
real model output.
