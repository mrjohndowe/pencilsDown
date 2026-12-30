# Changelog

## 0.1.39

- Automatically name ink layers, nested groups, and merged layers; organize the expandable layer stack with inherited group visibility and locks.
- Add per-layer and group opacity, seven blend modes, and configurable color overlay, outline, drop shadow, and outer glow. Save all layer styles with the draft and use the shared compositor in canvas, PNG export, and time-lapse.
- Merge down or merge a group into transparent editable raster ink (up to 2048 px); confirm before baking effects, and undo the merge before the next edit.

## 0.1.38

- Pen Mode forwards only actual stylus contacts to app controls and ink; canvas pan/zoom uses a separate stricter two-finger gate, with palm size, spacing, timing and pen-proximity checks. Enable Block all finger gestures for fully stylus-only input.
- Removed canvas rotation in all drawing modes; zoom, pan and Reset view remain.
- Single-click the stylus button to show or hide the reference image without deleting it or changing ink or trace lines. The action is configurable alongside the existing pen gestures; existing custom assignments are preserved.

## 0.1.37

- Restored automatic canvas recording, enabled by default: the first committed stroke starts a full-draft ink time-lapse.
- Stop recording saves a separate MP4 directly to Movies/pencilsDown (app storage on older Android versions), without requiring a preview or confirmation.
- Finish automatic recordings before opening another draft or creating a new one. Undo/redo and layer editing stay available during automatic recording; manual recording and time-lapse preview remain available.

## 0.1.36

- Restored native Pen Mode touch filtering across the canvas, toolbars, menus, and in-app dialogs; only a stylus can operate controls.
- Two deliberate fingers can still pan, pinch and rotate on the paper. Broad palm contacts, extra touches, long-resting contacts and touches during stylus input cannot start or continue canvas gestures.
- Kept toolbars visible and screen pinning optional.

## 0.1.35

- Kept the Fade brush and added a separate Fade Tool for lightening existing ink, with independent radius and strength and layer undo/redo.
- Pen Mode keeps all menus and controls available, blocks finger drawing, supports two-finger zoom, pan and rotation, and offers optional Android screen pinning.
- Added full-workspace Fit Screen, rectangular canvas presets with previews and custom dimensions, preserving existing artwork when resizing.
- Added persistent reference image, trace and drawing visibility controls and reference opacity without removing imported photos.

## 0.1.34

- Added the Fade brush, which fades strokes from opaque to transparent.
- Fixed Android compilation by registering the Fade brush icon in the brush picker.

## 0.1.33

- Pen only now hides the system navigation and status bars while drawing, so a palm can no longer leave the app through Home or open the notification shade. Swipe to reveal the bars when you need them.

## 0.1.32

- Each brush and tool now remembers its own size and opacity, restored when you switch back and across sessions.

## 0.1.31

- Brushes and tools now open in category sub-menus, with the current brush highlighted.
- Fixed crashes when undoing quickly or after the active layer's ink changed.

## 0.1.30

- Existing photo traces now open at the starting 25% detail that shows the original full trace, instead of keeping the old 100% setting.

## 0.1.29

- Added Pencils, Airbrushes, Markers, Crayons, and Pens categories to the brush picker.
- Added six pencil types, seven pen types, six new airbrushes, and two crayons.

## 0.1.28

- Photo trace lines now keep their original full detail at the starting 25% setting, and raising Detail adds finer lines than before.

## 0.1.27

- Photo trace lines now start at 25% detail, and the Detail slider adds finer lines in 5% steps up to 100%.

## 0.1.26

- The pen hover cursor now follows each brush's nib shape and true mark size, scaling with zoom.

## 0.1.25

- Trace lines now use a Detail slider, so you can choose how much fine edge and texture detail is traced.
- Brush size and opacity sliders snap to notches and show their current percentage.
- The collapsed brush controls tab can be dragged anywhere on the canvas.

## 0.1.24

- Added a Tattoo pen brush for crisp, even liner work.
- Smooth and round trace lines with anti-aliased thickness, following curved edges more accurately.
- Use the S Pen button: click once to show or hide the sketch, twice for trace lines, three times to cycle pens, or hold it for a pen wheel.
- Choose what each S Pen button gesture does, including undo, eraser, Pen only, and the pen wheel.

## 0.1.23

- Fixed Pen only still pinning the screen and blocking Back; Android Back and Home work normally again.

## 0.1.22

- Removed screen pinning and the Pen only Back override; Android Back and Home behave normally.
- Pen only mode now blocks single-finger and three-or-more-finger touches, rejects palm contact, keeps controls stylus-only, and allows exactly two-finger canvas gestures.

## 0.1.21

- Simplify photo trace lines to prominent outlines and major interior features, filtering fine texture and isolated marks.

## 0.1.20

- Adjust trace line thickness and opacity with a live preview saved per draft.
- Request Android screen pinning when Pen Mode is enabled and block Back from leaving the studio.
- Check for signed release updates and verify package, version, checksum and signing certificate before installation.

## 0.1.19

- Show trace lines on their own while keeping the photo, sketch, and drawing intact.
- Pick up faint details and color boundaries throughout the image, including along the edges.

## 0.1.18

- Added an optional photo trace guide that shows thin blue outlines over the photo or sketch and remembers its visibility per draft.

## 0.1.17

- Added an NSFW tag with hidden previews in Android and the web gallery.
- Added a GitHub Pages gallery with drawing submissions and credited PENUP artist showcases.

## 0.1.16

- Cached finished ink for smoother drawing and zooming on complex canvases.
- Limited Smudge and Smear updates to the affected part of each layer.
- Opened drafts and saved layer edits in the background, with rapid edits grouped into fewer writes.
- Made the bottom brush button return to the last brush after using Eraser or Smudge, and remembered that brush across sessions.

## 0.1.15

- Added a saved option to show or hide the Pen only hover cursor from the drawing menu.

## 0.1.14

- Added a Shadow brush for soft-edged, pressure-sensitive shading.
- Added a Smear brush that pulls existing ink into streaks on the active layer.
- Made the Pen only hover cursor smaller at all zoom levels.
- Reduced drawing and recording overhead with lighter stroke updates and draft saves, and paused time-lapse encoding during canvas gestures.

## 0.1.13

- Improved drawing and zoom responsiveness by keeping the live stroke separate from saved ink.
- Added eight recent colors to the RGB picker and saved them across sessions.
- Applied the selected sketch thickness to the canvas immediately and saved it in the draft.
- Added a stylus hover cursor in Pen only mode to preview the mark position and brush size.

## 0.1.12

- Applied Pen only to the canvas, controls, menus, and dialogs. Stylus input takes priority, and finger gestures require two contacts.

## 0.1.11

- Moved stroke autosaves to the background and combined pending writes.
- Kept drawing and zooming available while time-lapse previews render.

## 0.1.10

- Added an optional time-lapse export from the drawing menu with a preview before saving.
- Removed idle gaps and repeated stationary samples from time-lapse playback.

## 0.1.9

- Added a live sketch preview to the line thickness dialog before applying changes.
- Improved pinch-to-zoom and pan responsiveness by reusing the rendered drawing.

## 0.1.8

- Improved photo sketches to bring out fine, low-contrast lines for tracing.
- Added quarter-step sketch line thickness from 1.00 to 5.00.

## 0.1.7

- Added tool icons and rendered stroke samples to the brush picker.
- Added angled pen tips, textured pencils, chisel markers, and a layer-local Smudge tool.
- Added a custom RGB color picker with exact channel values.
- Added playback and an explicit save or discard step for time-lapse recordings.

## 0.1.6

- Expanded the paper to nearly the full drawing area and moved drawing commands into compact icon toolbars.
- Added floating brush sliders and a narrower layer panel with square thumbnails, plus a focus button that hides both panels.

## 0.1.5

- Added a canvas-first drawing workspace with a top toolbar, a brush control rail, and a row of drawing tools.
- Added a collapsible right-side Layers panel with thumbnails, visibility controls, and layer locking.

## 0.1.4

- Added a dark splash screen with the pencilsDown logo and the app version beneath the studio title.

## 0.1.3

- Added ink opacity to the Colors menu, plus a highlighter and fine and soft airbrushes.
- Added explicit recording controls that automatically save each finished time-lapse as a separate MP4.

## 0.1.2

- Added canvas zoom and pan, visible ink layers, selectable sketch line thickness, and a Record button above the canvas.
- Added stylus-only drawing with five pressure-sensitive pen, pencil, and marker tools.
- Added a layer-specific eraser and a collapsible color menu.
- Show full-color reference photos at full opacity.

## 0.1.1

- Build and test the Android app on GitHub Actions for pull requests and updates to main.
- Publish an installable debug APK and SHA-256 checksum as a GitHub prerelease after a successful build.

## 0.1.0

- Added the dark-mode drawing studio, local drafts, coloring pages, templates, video lesson, drawing challenge, photo-to-sketch conversion, and ink-only MP4 export.
- Added an on-device community preview for posts, likes, comments, and follows.

