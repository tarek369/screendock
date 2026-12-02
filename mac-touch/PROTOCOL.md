# ScreenDock Touch protocol v1

Tablet (ScreenDock, Android) → Mac (ScreenDock Touch helper). Implementations:
`app/src/main/java/com/cressu/screendock/touch/TouchProtocol.kt` + `MacTouchLink.kt` (tablet) and
`mac-touch/Sources/TouchCore/TouchProtocol.swift` + `ScreenDockTouch/TouchServer.swift` (Mac).
Both test suites check the same vectors (computed independently with Python `hashlib`/`hmac`).

## Transport
TCP, port **47610** on the Mac. The tablet connects to the address of the Mac that is mirroring to
it (taken from the AirPlay connection). UTF-8, one message per line (`\n`).

## Handshake
1. Mac → tablet: `{"t":"hello","v":1,"app":"0.1.0","mid":<mac id>,"name":<Mac name>,"pk":<b64 X9.63 P-256>,"nonce":<b64 16 bytes>}`
   (a fresh key pair and nonce per connection). The tablet refuses helpers older than `HelperVersion.MINIMUM`.
2. Tablet: fresh P-256 key; `shared = ECDH(tablet, mac)` (32-byte x coordinate).
   - **Known Mac** (tablet stores `pairSecret` for `mid`): `{"t":"auth","id","name","pk","w","h","proof"}` with
     `proof = hex HMAC(pairSecret, "auth" | nonce | pkTablet | pkMac)`.
   - **New Mac**: `{"t":"pair","id","name","pk","w","h"}`. Both sides show
     `sas = SHA-256("screendock-touch sas" | shared | pkTablet | pkMac)[0..4] (big-endian) mod 10^6` (6 digits).
     The Mac answers `{"t":"confirm"}` and asks the user (Allow / Don't Allow, 60 s, at most 3 prompts per
     10 minutes, one at a time). On Allow both store `pairSecret = HMAC(shared, "screendock-touch pair")`.
3. Mac → tablet: `{"t":"ready","paired":bool,"accessibility":bool}` or `{"t":"error","code":"unpaired|denied|bad_hello|bad_key"}`.
   On `unpaired` the tablet forgets its secret and pairs again on the next connection.

`sessionKey = HMAC(pairSecret, "session" | nonce | pkTablet | pkMac)` (HMAC-SHA256 throughout).

## Messages (after "ready")
Each line is `<json>\t<hex HMAC(sessionKey, json)>`; `"s"` (sequence) must increase. The Mac drops any
line with a bad MAC, a replayed/old sequence or a malformed body. Coordinates are normalized 0..1 on
the mirrored picture.

| `t` | fields | Mac action |
|---|---|---|
| `down` / `move` / `up` | `x`, `y` | left button press / drag / release (quick repeat = double-click) |
| `rclick` | `x`, `y` | right click |
| `scroll` | `x`, `y`, `dx`, `dy` (fraction of the picture) | pixel scroll, natural direction |
| `text` | `text` (≤ 64 chars) | typed as Unicode |
| `key` | `k` (named key or `char:<c>`), `m` (`cmd`,`shift`,`alt`,`ctrl`) | key press with modifiers (ANSI key positions) |

## Which display
AirPlay displays report model `'airp'`. Extended ("Use as Separate Display"): that display. Mirrored:
the display it mirrors (or the main display when macOS does not list it).
