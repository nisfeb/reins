# reins turn images: design

2026-10-12

Send screenshots and other images to an agent as part of a turn, from the desktop client (paste or file picker) and the Android client (photo picker or the system Share sheet). Builds on the 2026-06-10 design and the 2026-10-12 fleet dispatch design.

## Goals

- A turn can carry up to 4 images beside its text.
- Claude Code and Hermes both receive the images as real image input, not as file paths.
- Screenshots land small enough to cross ames quickly.
- On Android, sharing a screenshot from the screenshot notification or the gallery opens reins with the image attached.

## Non-goals

- Images in agent output (agents replying with images).
- Non-image files.
- Keeping images in the ship's session log. The ship stays a relay for them.

## Size and format

- The client downscales every image before sending: the long edge is capped at 1568 px (the size Claude reads at full detail), and the result is re-encoded as JPEG at quality 85. A typical screenshot lands at 150 to 400 KB.
- A PNG whose re-encoded JPEG would be larger than the original PNG at the same size is sent as PNG.
- At most 4 images per turn. The client refuses a fifth.
- Wire form: `{"mime": "image/jpeg" | "image/png", "data": "<base64>"}`.

## Protocol changes

Client → ship (`%reins-do`, JSON): `send-turn` gains an optional `images` array of the wire form above. Missing means none.

Ship types (`sur/reins.hoon`):

```hoon
+$  image  [mime=@t data=@t]                        ::  data is base64
+$  command
  $%  ...
      [%send-turn =sid text=@t images=(list image)]
      ...
  ==
```

- `de-command` reads `images` leniently: a malformed entry is dropped, a missing array is `~`. A mime other than `image/jpeg`, `image/png`, `image/webp` or `image/gif` is dropped.
- The controller forwards the command over ames unchanged, and the host's `en-harness-req` puts `images` into the lick `send` request. The ship never decodes image data.
- Internal callers (the task loop's prompts) pass `~`.

Ship → harness (lick `send` request): `{"action": "send", "sid": ..., "text": ..., "images": [...]}`. `images` is optional in the harness parser.

## Harness and drivers

- `DriverSession.send(text, images?)` where `images` is `Array<{ mime: string; data: string }>`.
- **Claude Code:** the user message content becomes the text block followed by one `{"type": "image", "source": {"type": "base64", "media_type": mime, "data": data}}` block per image. The first-turn preamble still goes into the text block.
- **Hermes (ACP):** each image becomes a prompt content block `{"type": "image", "mimeType": mime, "data": data}` after the text block.
- **Echo:** outputs `echo: <text>` and, when images are present, `[images: N]`, so tests can see them arrive.
- `DeferredSession` buffers `send` with its images like any other call.

## Client

Shared:

- The composer holds up to 4 pending images, shown as small removable thumbnails above the text field.
- Sending clears them and appends an outgoing bubble that shows the text and the thumbnails (client-side echo, as today's text echo works).
- Downscaling runs off the UI thread. A decode failure shows "couldn't read that image" and adds nothing.

Desktop:

- Ctrl+V (Cmd+V on macOS) in the composer attaches a clipboard image. Text pastes as before.
- A paperclip button opens a file chooser filtered to images.

Android:

- A paperclip button opens the system photo picker (`PickMultipleVisualMedia`, max 4).
- The manifest declares an `ACTION_SEND` and `ACTION_SEND_MULTIPLE` intent filter for `image/*`. A shared image opens reins. If a session screen is open, the images attach to it. Otherwise reins opens the session list with a banner, "Pick a session for this image", and attaches the images to the session you open next.

## Error handling

- Oversized input (above 20 MB raw) is refused at pick time with a message.
- A host on an old desk without `images` support: the controller's poke would nack, and the session shows the nack as today. Both comets and ricsul get the new desk together.
- A driver that cannot take images (none today) ignores them and says so in an output line.

## Testing

- Hoon: `de-command` with and without `images`, a bad entry dropped, a bad mime dropped; `en-harness-req` carries them; the task loop still sends `~`.
- Harness: envelope parse with and without `images`; Claude driver builds image blocks (stubbed query); Hermes driver sends ACP image blocks (fake ACP echoes them); echo reports the count; DeferredSession replays images.
- Client: wire builder includes `images` only when non-empty; downscale keeps aspect, caps the long edge, picks PNG when smaller; the composer caps at 4; UI smoke: attach then remove a thumbnail.
- e2e: the fleet e2e sends one small image through ~fus → ~dux → echo and sees `[images: 1]`.
