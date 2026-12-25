# Flipper0

Auction house flips for Hypixel SkyBlock, shown live in chat.

Flipper0 has two parts:

- **`server/`**: a small Node.js service you run yourself (a home server, a VPS, your own PC). It watches Hypixel's
  public SkyBlock auction API, finds BIN listings priced under the market and streams them out.
- **`mod/`**: a Fabric client mod for Minecraft 26.2. It connects to *your* server and posts each flip that passes
  your filter in chat. Click a flip to open the auction.

Nothing is hosted for you and no addresses or tokens are built in: every player points the mod at a server they run
or were given access to.

The mod only reads and displays. It never buys, clicks or sends anything on its own: you open and buy every auction
yourself.

## How flips are found

- **Every 8 s**, page 0 of `/v2/skyblock/auctions` (new listings land there first).
- **Every 10 min**, every page, to rebuild the lowest-BIN price of each item.
- **Every minute**, `/v2/skyblock/auctions_ended`, for real sale prices: 3-day median, sales per day and price swing.

A new BIN is a flip when its price is under both the next cheapest BIN of the same item and its recent median sale (if
the item sells often enough to have one), by at least the server's minimum after auction house fees (listing fee plus
the 1% claim tax). Pets are keyed by type, rarity and level band (100/200); single-enchant books by enchant and level.

Volume, medians and price swing need a few hours of sales history after a fresh start.

## Server

Needs Node.js 20 or newer. It has no dependencies.

```sh
cd server
cp .env.example .env      # then edit .env
npm test
npm start                 # or: pm2 start ecosystem.config.js
```


### Sign-in (no keys)

Players sign in with their Minecraft account automatically, the same way a Minecraft server checks you when you join:
the server gives the mod a one-time id, the mod tells Mojang's session server it joined that id, and the server asks
Mojang (`hasJoined`) which account did. The player's Minecraft access token only ever goes to Mojang; the Flipper0
server sees just the username and gets back the account's UUID. It then hands the mod a random session token that
expires after 12 hours and is kept in memory on both sides, never written to disk.

In `.env`, choose who may sign in:

- `FLIPPER0_ALLOW=Name1,Name2,<uuid>`: only these Minecraft accounts.
- `FLIPPER0_OPEN=1`: any genuine Minecraft account.

`HOST=127.0.0.1` keeps it local (put a reverse proxy with HTTPS in front). `HOST=0.0.0.0` serves your LAN or
Tailscale. If you expose it to the internet, use HTTPS so session tokens aren't sent in clear text.

| Endpoint | |
| --- | --- |
| `GET /health` | `{ ok: true }`, no sign-in |
| `POST /v1/auth/challenge` | `{ serverId }`, single use, 60 s |
| `POST /v1/auth/verify` | `{ username, serverId }` -> `{ token, name, expiresAt }` |
| `GET /v1/status` | scanner status |
| `GET /v1/flips?after=<ms>` | recent flips |
| `GET /v1/stream` | Server-Sent Events, one `flip` event per flip |

Send the session token as `Authorization: Bearer <token>`.

## Mod

Needs Fabric Loader 0.19.3+, Fabric API and Java 25. Build with `cd mod && ./gradlew build`; the jar is in
`mod/build/libs/`.

Everything is in one place: run **`/flipper0`** to open the settings screen. There are no other commands.

| In the screen | |
| --- | --- |
| Status line | whether you're connected, who you're signed in as, flips received |
| Min profit, min margin %, min sales/day, max cost | the basic filter |
| Max sell days, max swing %, min item age, priority profit | the stricter filter |
| Server | your Flipper0 server, e.g. `http://<server-ip>:3010` |
| Feed / Sound / Hypixel only / Finder | toggles |
| High margin preset / Default preset | load a filter preset |
| Open key | set the key that opens the newest flip |
| Open best flip | open the most profitable flip from the last 20 s |
| Test line | show an example flip in chat |
| Reload file | re-read `config/flipper0.json` after editing it by hand |

### Opening flips

When a flip shows up in chat, press your **Open key** (Options > Controls > Key Binds > Flipper0, or the button in
`/flipper0`) and the auction opens. You press Buy yourself: the mod never buys for you. The key opens the newest flip
from the last 30 seconds that you haven't opened yet. Clicking the chat line does the same.

### Filter

`config/flipper0.json` holds the whole filter. On top of what the screen shows, it has:

- `rules`: extra margin rules, e.g. "8-15M profit needs 12%+".
- `blacklist` / `whitelist`: words matched against the item name and key.

The **High margin** preset: 8M+ profit, 8%+, sells at least once a day, sells within 2 days, price swing under 40%, no
items under 7 days old, 8-15M flips need 12%+, buys over 250M need 12%+, 30M+ flips are priority.

## License

MIT
