# Screen protocol (M3)

echod draws its own screens, the same ones an Echo Show draws (clock, weather, cards, the drawer, call
and timer pages), on a canvas in memory. The app owns the real display: it puts what echod sends on
the screen, and sends back where fingers go. This is the app's side; the daemon's is
`echod/internal/lib/panelscreen` in techo5's panel build.

Only the app's own user may connect: the app checks each connection's peer credentials and closes
any other caller (`LocalPeer`).

## The socket

One abstract local socket, **`techo5.screen`** (`LocalServerSocket("techo5.screen")`), served by
`PanelService` from the moment it starts, one connection at a time, like `techo5.mic` and
`techo5.spk`. The screen and the touchscreen in echod share the one connection. When it ends, accept
the next: echod connects again by itself, and sends the whole canvas again on a new connection.

All numbers are little-endian.

## App to echod

### Hello (first, once per connection)

| Bytes | Field | |
|---|---|---|
| 4 | magic | ASCII `T5P1` |
| 2 | width | canvas width in pixels |
| 2 | height | canvas height in pixels |
| 2 | density | the panel's dpi (`DisplayMetrics.densityDpi`), for the log |
| 2 | flags | 0 |

Send it as soon as the connection is accepted, from the service: it must not wait for the activity.
echod gives up after 10 seconds without one.

**Choosing the canvas.** The layouts are the Echo Show's, drawn for landscape at 960 wide and scaled by
width; they are known good at 960x480, 1280x800 (Show 8) and 1920x1080 (Skylight). So
(`Standing.canvas`):

1. Take the display's real size (`getRealSize`), whichever way round it is given.
2. If the longer side is over 1920, scale both sides down to make it 1920. Round to whole pixels.
   Smaller displays get their own pixels: scaled down further, text and tiles come out soft
   (techo5-panel#15).
3. Send it the way the tablet stands: the longer side as the width in landscape, as the height in
   portrait. The two are the same size, turned.
4. Width and height must each be 240 to 1920, or echod drops the connection.

| Tablet | Panel | Canvas in landscape | Canvas in portrait |
|---|---|---|---|
| Fire HD 8 (10th gen) | 1280x800 | 1280x800 (a Show 8) | 800x1280 |
| Fire HD 10 (9th gen) | 1920x1200 | 1920x1200 | 1200x1920 |
| Galaxy Tab S6 Lite | 2000x1200 | 1920x1152 | 1152x1920 |

echod is told nothing else about the way the tablet stands: a canvas taller than it is wide is
portrait. It draws the streamed dashboard over the whole of a portrait canvas, and every other page
in its landscape layout on a band across the middle, as wide as the canvas and the tablet's own
landscape shape, with the skin's background color above and below.

**Which way the tablet stands** (`Standing`, `MainActivity`). There is no setting: the way the tablet
is held decides. The activity is held in `sensorLandscape` or `sensorPortrait`, and watches the tilt
(`OrientationEventListener`) while it is in front. Once the tablet has stood upright the other way
for 3 seconds without a break, the activity turns and the choice is remembered (one preferences
file, written only then). Lying flat gives no reading, and neither does the slant between the two
ways, so a tablet in a flat frame, one picked up and put down again, and one with no accelerometer
stay as they were. The remembered choice is where the activity starts and what the service's hello
says while no activity is up. A new install, and every install from before the panel could turn,
is in landscape until the tablet is turned.

**On a turn** the app ends the screen connection (`ScreenLink.turned`). echod connects again by
itself, as it does after an app restart, and the new hello carries the new canvas. From the turn
until the first frame of the new connection, which is the whole canvas, the app draws black and
sends no touches: the picture it has is the other shape.

### Touch (`'T'`, 7 bytes)

| Bytes | Field | |
|---|---|---|
| 1 | `'T'` (0x54) | |
| 1 | action | 0 down, 1 move, 2 up |
| 1 | pointer | `MotionEvent` pointer id, 0 to 9 |
| 2 | x | canvas pixels, 0 to width-1 |
| 2 | y | canvas pixels, 0 to height-1 |

From the activity's `onTouchEvent`: `ACTION_DOWN`/`ACTION_POINTER_DOWN` are down,
`ACTION_MOVE` is a move for every pointer, `ACTION_UP`/`ACTION_POINTER_UP` are up, and
`ACTION_CANCEL` is an up for every pointer still down. Map from view pixels to canvas pixels through
the same scaling the frames are drawn with. echod turns these into the Show's gestures (tap, swipes,
the volume drag) with the Show's own code, so send the raw finger, not gestures. Batch nothing:
one record per pointer per event is fine.

Anything else sent to echod ends the connection.

## echod to app

### Frame (`'F'`)

| Bytes | Field | |
|---|---|---|
| 1 | `'F'` (0x46) | |
| 2 | x | left of the rectangle that changed |
| 2 | y | top |
| 2 | w | |
| 2 | h | |
| w*h*4 | pixels | RGBA, 8 bits each, rows top to bottom, no padding |

The first frame on a connection is the whole canvas; after that only the smallest rectangle holding
every pixel that changed. Keep one `Bitmap` the canvas's size (`ARGB_8888`, whose memory order is
R, G, B, A), copy each rectangle into it (`Bitmap.setPixels` from converted ints, or
`copyPixelsFromBuffer` into a scratch bitmap of the rectangle's size and `Canvas.drawBitmap` it in),
then invalidate. Draw the bitmap scaled to fill the view (`drawBitmap(bmp, null, viewRect, paint)`
with filtering on). Alpha is always 255. A hello with another canvas than the last one's gets a new
bitmap, and nothing is drawn from it until its first frame has landed.

Keep the bitmap in the service, not the activity: frames arrive while the activity is gone, and the
activity draws the latest bitmap when it comes back.

How often: about once a second when idle (the clock), faster during a voice turn, a swipe, or the
volume overlay. A clock tick is a few rows; a page change is most of the canvas, about 4 MB at
1280x800.

### Backlight (`'B'`, 3 bytes)

| Bytes | Field | |
|---|---|---|
| 1 | `'B'` (0x42) | |
| 2 | level | 0 to 255 |

- **0** is the screen off: dim the window to black (`WindowManager.LayoutParams.screenBrightness = 0`
  and draw black) and let `FLAG_KEEP_SCREEN_ON` go, so Android can sleep the panel. Without the
  system permission an app cannot switch the panel off itself; black and dimmed is the panel's off.
- **1 to 255** is a brightness: `screenBrightness = level / 255f` on the window, and
  `FLAG_KEEP_SCREEN_ON` held, so the panel stays on as an Echo's does. If the screen went to sleep
  while it was off, wake it (a `FULL_WAKE_LOCK` with `ACQUIRE_CAUSES_WAKEUP`, released at once, or
  `setTurnScreenOn(true)` on the activity) and bring the activity to the front.

echod's night light uses low levels (1 to about 20), so do not floor them.

## Not covered yet

- The activity's own content beyond the canvas (the setup text it shows today) goes once the canvas
  is up.
- A screen turned on or off by the user (power button) is not reported to echod.
- Echo-only pieces of the display (camera view, lens cover) stay off on a panel.
