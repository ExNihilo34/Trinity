# Phone link

The Trinity iPhone app can ask this PC for pictures and videos. The PC does the work and keeps the files.

## Turn it on

1. In Trinity, open **Settings** and turn on **Phone link**. It is off until you do.
2. Windows may ask whether Trinity may use the network. Allow **private networks** only.
3. Click **Pair a phone**. On the phone, enter the address and the code shown on the PC.

The address marked *Tailscale* works away from home. The other works on your home network. Trinity has to be open.

**Remove** next to a phone ends its access at once.

![Pairing a phone in Settings](phone.png)

## How it stays private

- Connections from the open internet are dropped. Only home network and Tailscale addresses are accepted.
- Everything is encrypted. The phone remembers the PC's certificate while pairing and refuses any other.
- A code works once, for five minutes, and stops after five wrong tries. The phone and the PC both prove they know it without sending it.
- The PC keeps a fingerprint of each phone's key, not the key. Windows encrypts that file for your account.
- A phone sees gallery files by number. It can't see folders, change settings, download models or delete anything.
- Pictures sent from a phone wait in a temporary folder that is cleared when the link turns off.

## Requests

Port 8793, HTTPS, JSON. Errors are `{"error":"a sentence"}`.

Pairing key: the 12 characters of the code in capitals without dashes, as UTF-8. `FP` is the SHA-256 of the certificate the phone sees, in uppercase hex.

| Request | Answer |
| --- | --- |
| `GET /v1/hello` | `{app, api}`, without signing in |
| `POST /v1/pair {device, proof}` | `{token, proof}`. The phone sends lowercase hex HMAC-SHA256 of `trinity-phone\|FP` and checks the answer against `trinity-pc\|FP`. |
| `DELETE /v1/pairing` | Forgets this phone |
| `GET /v1/status` | `{version, model, modes, styles, moves, sizes, videoSizes, jobs}` |
| `POST /v1/uploads` | `{id}` for a JPEG or PNG body up to 30 MB |
| `POST /v1/jobs` | `202 {jobs}`. Fields: `mode, prompt, avoid, style, width, height, steps, seed, count, enhance, source, strength, move, seconds, loop, music, client_id` |
| `GET /v1/jobs`, `GET /v1/jobs/{id}` | The work and its progress |
| `DELETE /v1/jobs/{id}` | Stops it |
| `GET /v1/jobs/{id}/preview` | PNG of the picture so far |
| `GET /v1/results?offset=0&limit=60` | `{total, results}`, newest first |
| `GET /v1/results/{id}/thumb` | Small PNG |
| `GET /v1/results/{id}/file` | The full file. Supports ranges. |
| `POST /v1/results/{id}/favorite {favorite}` | The changed result |

Every request except the first two needs `Authorization: Bearer <token>`. Repeating a `client_id` returns the first jobs instead of making new ones.
