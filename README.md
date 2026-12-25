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

In `.env`, set `FLIPPER0_TOKENS` to one or more random tokens (one per person), for example:

```sh
node -e "console.log(require('crypto').randomBytes(24).toString('base64url'))"
```

`HOST=127.0.0.1` keeps it local (put a reverse proxy with HTTPS in front). `HOST=0.0.0.0` serves your LAN. If you
expose it to the internet, use HTTPS so tokens aren't sent in clear text.

| Endpoint | |
| --- | --- |
| `GET /health` | `{ ok: true }`, no token |
| `GET /v1/status` | scanner status |
| `GET /v1/flips?after=<ms>` | recent flips |
| `GET /v1/stream` | Server-Sent Events, one `flip` event per flip |

Send the token as `Authorization: Bearer <token>`.

## Mod

Needs Fabric Loader 0.19.3+, Fabric API and Java 25. Build with `cd mod && ./gradlew build`; the jar is in
`mod/build/libs/`.

In game, run `/flipper0` to open the settings screen, set your server and filter, and pick an **Open key**. Then set your token:

```
/flipper0 token <your token>
```

| Command | |
| --- | --- |
| `/flipper0` | open the settings screen: profit, margin, sales/day, max cost, sell time, price swing, item age, presets, server and open key |
| `/flipper0 status` | connection status and filter |
| `/flipper0 on` / `off` | turn the feed on or off |
| `/flipper0 server <url>` / `token <token>` | where to connect |
| `/flipper0 preset highmargin` / `default` | load a filter preset |
| `/flipper0 minprofit 8m`, `minpercent 8`, `minvolume 1`, `maxcost 500m` | tune the filter |
| `/flipper0 best` | open the best flip from the last 20 s |
| `/flipper0 sound`, `/flipper0 hypixelonly` | toggles |
| `/flipper0 reload` | reload `config/flipper0.json` after editing it |
| `/flipper0 test` | show a sample flip line |

### Opening flips

When a flip shows up in chat, press your **Open key** (Options > Controls > Key Binds > Flipper0, or the button in
`/flipper0`) and the auction opens. You press Buy yourself: the mod never buys for you. The key opens the newest flip
from the last 30 seconds that you haven't opened yet. Clicking the chat line does the same.

### Filter

`config/flipper0.json` holds the whole filter. On top of the basics, it has:

- `maxSellDays`: hide items that take longer than this to sell.
- `maxVolatility`: hide items whose sale prices swing more than this many percent.
- `minAgeDays`: hide items first seen less than this many days ago.
- `rules`: extra margin rules, e.g. "8-15M profit needs 12%+".
- `blacklist` / `whitelist`: words matched against the item name and key.
- `priorityProfit`: flips at or over this profit play a higher sound and win `/flipper0 best`.

The **highmargin** preset: 8M+ profit, 8%+, sells at least once a day, sells within 2 days, price swing under 40%, no
items under 7 days old, 8-15M flips need 12%+, buys over 250M need 12%+, 30M+ flips are priority.

## License

MIT
