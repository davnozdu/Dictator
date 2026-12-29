# Shared clipboard relay

A small Cloudflare Worker that passes copied text between the keyboard and
[LLM-dict](https://github.com/davnozdu/LLM-dict) on the computer.

- **It cannot read anything.** Both sides encrypt with AES-256-GCM. The key is in the link that joins the devices and
  never reaches the relay, which knows only the hash of a token derived from it. Everybody else gets a 403.
- **It keeps little:** the last 200 entries, for 7 days at most, up to 128 KB each.
- **It fits the free plan** of Cloudflare. The connections hibernate, so an idle computer costs nothing, and the phone
  is connected only while the keyboard is open or something has to be sent. Beyond the free limits (100,000 requests a
  day) requests fail until midnight UTC; nothing is charged on the free plan.

## Set up

Needs Node.js and a Cloudflare account (`npx wrangler login`).

```sh
node setup.mjs ~/clipboard-link.txt
```

This deploys the Worker `dictator-clipboard` and writes the link into the file. Paste it into LLM-dict, which shows it
as a code for the phone. **Whoever has the link can read what you copy.** Running it again makes a new link and locks
out the devices that have the old one.

To remove everything: `npx wrangler delete`.

## Protocol

The steps are described where they are implemented: `src/index.js` for the messages, and
`lib/dictate-core/…/dictate/clipboard/ClipboardLink.kt` for the link and the encryption. An entry is JSON:
`{"id": "<uuid>", "device": "<name>", "at": <ms>, "text": "…"}`.
