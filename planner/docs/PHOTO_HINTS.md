# Photo hints

File › Models › **Look for likely problems in photos** looks over full-size photos after landing and marks places that may
be a crack, rust, a missing or loose part, plants on a line or standing water. They are **hints to review, never findings**.

## What happens

1. The first time, on your click, the planner downloads the model (155 MB) from huggingface.co: one fixed file, checked by
   its SHA-256, kept in the planner's own folder. After that it needs no internet. There is no account, key or fee.
2. You pick the original photos from the drone's card (up to 400 at a time). Each is cut into overlapping 1600-pixel squares (6 for a
   12 MP photo) and each square goes through the model on this PC, in a separate process. Photos never leave the PC.
3. Each hint is a box with the model's own score. A slider sets how sure the model must be (starts at 35%).
4. **Show on the map** marks each photo with hints at the GPS position in the photo. That is where the drone was, not the spot
   the box shows.
5. You tick the hints worth keeping. **Add to an inspection report** opens the HTML report shared from the phone app and saves a copy
   with a "Hints to review" section before its footer; the phone's own problems aren't changed. **Save as its own report** makes a report with
   only the hints.

## The model

OWLv2 base patch16 ensemble by Google, Apache-2.0, in the 8-bit ONNX copy `Xenova/owlv2-base-patch16-ensemble` at commit
`358216f`. It runs with ONNX Runtime (Microsoft, MIT) on the processor. It finds things from a short description and **was not
trained on defects**, so its score isn't the chance that something is wrong. The descriptions are in
`src/core/models/photoHints.ts`, already turned into the model's word numbers, next to ordinary things (tree, river, window) that a
square must not look more like.

## What a small trial showed

On 22 public pictures from Wikimedia Commons, with the settings above at 35%: 8 of 11 pictures from categories about cracks, damage and
puddles got at least one hint, and so did 5 of 11 ordinary pictures of pylons, bridges, houses and brick fronts. Those counts are per
picture; whether each box was on the right thing was only looked at by eye. Brick house fronts drew the most false hints. In an earlier run a plain
crack across a wall got none. No drone photos and no known set of real defects have been tried, so there is no accuracy figure to quote.

On GitHub's 4-core machines a square took 3 to 7 seconds, so a 12 MP photo takes roughly 20 to 40 seconds. The packaged Windows app was run once there with
the real model: it downloaded it, looked at two photos in 76 seconds and gave 10 hints.
It uses the processor only, not the graphics card.
