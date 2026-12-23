<!-- github-only -->
<div align="center">

# Better-LagWatch

**Find out what is lagging your NeoForge server, where it is and how to fix it.**

[![CI](https://github.com/sennecools/Better-LagWatch/actions/workflows/ci.yml/badge.svg)](https://github.com/sennecools/Better-LagWatch/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/sennecools/Better-LagWatch?label=version&color=blue)](https://github.com/sennecools/Better-LagWatch/releases)
[![Minecraft 1.21.1](https://img.shields.io/badge/minecraft-1.21.1-62B47A)](#compatibility)
[![NeoForge 21.1.234+](https://img.shields.io/badge/NeoForge-21.1.234%2B-F16436)](#compatibility)
[![Side: server, client optional](https://img.shields.io/badge/side-server%20%28client%20optional%29-4FACFE)](#compatibility)
[![License: MIT](https://img.shields.io/badge/license-MIT-lightgrey)](LICENSE)

</div>

<!-- /github-only -->
Better-LagWatch measures how much tick time each machine, entity and AE2 network costs. It lists the worst ones in chat
and on a local web dashboard, with coordinates and a suggested fix.

**Minecraft 1.21.1** · **NeoForge 21.1.234 or newer (21.1.x)** · **Java 21** · Server-side, no client install needed

## Screenshots

**Simple** shows what to fix first and which bases and mods cost the most.

![Simple view with a lagging server, five causes with a fix each, and lag by team and by mod](docs/screenshots/simple.png)

**Technical** shows every tick of the scan, followed by each ME network and source.

![Technical view with tick time statistics and a timeline of MSPT, TPS, entities and loaded chunks](docs/screenshots/technical.png)

## Features

- **World scan** for admins: every loaded dimension, ranked by cost, with teleport and highlight buttons.
- **Claim scan** for players: only shows lag inside land claimed by them or their team.
- **Automatic scan** when the server keeps lagging, with an optional Discord alert.
- **[Hotspot inspectors](#hotspot-inspectors)** that look at the worst machines and explain why they are expensive.
- **[Heatmap overlay](#heatmap-overlay)** in the world, in the style of Observable, for players who also have the mod.
- **[Web dashboard](#dashboard)** with all saved reports. It runs inside the server; nothing else to install.
- **[Vercel viewer](#sharing-reports-with-the-vercel-viewer)** you can host yourself to share reports with a link.
- **Low overhead:** machines and entities are only timed during a scan.

## Quickstart

1. **Add the mod.** Stop the server and put the jar from [Releases](https://github.com/sennecools/Better-LagWatch/releases)
   in its `mods` folder. No release there yet? [Build it from source](#building-from-source).
2. **Start the server.** This creates `config/betterlagwatch.json`. The defaults work, so you can leave it alone for now.
3. **Run your first scan.** Join as an operator and type `/lagwatch world`. After 8 seconds, type `/lagwatch top` to see
   the results.
4. **Open the dashboard** at `http://127.0.0.1:8790` on the server machine. Is the server somewhere else? See
   [Dashboard](#dashboard).

## Compatibility

| Where or what | Needed? | What it adds |
|---|---|---|
| Server | **Required** | Everything except the heatmap overlay |
| Client | Optional | The heatmap overlay. Players without the mod can still join |
| FTB Chunks + FTB Teams (2101.1 or newer) | Optional | Claim scans, team names and force-loaded chunks. **Without them, claim scans find nothing**; world scans still work |
| Applied Energistics 2 | Optional | Cost per ME network and device |
| Integrated Dynamics | Optional | Cost per network part |

The [hotspot inspectors](#hotspot-inspectors) support more mods.

## Commands and permissions

| Command | Who | What it does |
|---|---|---|
| `/lagwatch` or `/lagwatch scan` | Everyone | Scans your own and your team's claims |
| `/lagwatch top` | Everyone | Likely problems and most expensive sources in your latest report |
| `/lagwatch ae2` | Everyone | Only the AE2 sources. Whole ME networks are shown to admins only |
| `/lagwatch chunks` | Everyone | Most expensive chunks |
| `/lagwatch highlight <dim> <x> <y> <z>` | Everyone | Outlines a source from your latest report for 20 seconds, only for you |
| `/lagwatch overlay [on\|off\|clear]` | Everyone, mod needed on the client | Shows, turns off or clears the heatmap within 64 blocks |
| `/lagwatch world [seconds]` | Admin | Scans all loaded dimensions for 1 to 120 seconds, 8 by default |
| `/lagwatch tp <dim> <x> <y> <z>` | Admin | Teleports you to a source |
| `/lagwatch testalert` | Admin | Sends a test message to your Discord webhook |

**Admin** means operator permission level 2 or higher. There are no separate permission nodes. Players only ever see
sources inside their own claims.

`world` and `testalert` also work from the server console. The other commands need a player. You rarely have to type
`highlight` or `tp`: click the buttons in the chat results.

## Hotspot inspectors

When a scan ends, the mod looks at the most expensive supported machines as they are at that moment. The report then says
what it found and what to change.

| Mod | What is inspected |
|---|---|
| Applied Energistics 2, ExtendedAE | Buses and pattern providers: slots scanned, empty or full targets, items that are stuck |
| Botany Pots | Soil and crop, full output slots, the storage below hopper pots |
| Super Factory Manager | Timers, recent run times, labels on empty positions |
| Create | Saws, and machines that work on a basin |
| Just Dire Things | Clickers, block placers and fluid collectors: tick speed, area and redstone mode |
| Mekanism | Logistical transporters: items without a destination, sides that pull |

Inspectors never load chunks, and stop starting new checks after about 25 ms per scan. Machines beyond that limit are still
listed, just without this explanation.

## Heatmap overlay

With the mod on your client, every measured block near you gets a coloured box with its cost per tick, similar to
Observable. The overlay appears when your scan finishes. Admins also get it after world and automatic scans.

| Colour | Cost per tick |
|---|---|
| Green | Less than 1 ms |
| Yellow | 1 ms or more |
| Orange | 2.5 ms or more |
| Red, pulsing | 5 ms or more |

- It shows sources within 64 blocks and follows you as you move, up to the 1,024 most expensive ones.
- It shows the **last finished scan**, not live values. Scan again after a change.
- Walls hide it, except for spectators.
- No mod on your client? The **[Highlight]** button in chat still outlines one source at a time.

## Configuration

The settings are in `config/betterlagwatch.json`. **Restart the server after a change.** This is the complete default
file:

```json
{
  "serverName": "Minecraft Server",
  "discordWebhookUrl": "",
  "discordAlertMention": "",
  "discordAlertCooldownMinutes": 15,
  "thresholdMs": 45.0,
  "sustainedSeconds": 10,
  "autoSeconds": 8,
  "alertCooldownSeconds": 300,
  "scanSeconds": 5,
  "scanCooldownSeconds": 120,
  "startupGraceSeconds": 60,
  "autoMinTicks": 20,
  "webUi": {
    "enabled": true,
    "bindHost": "127.0.0.1",
    "port": 8790,
    "publicBaseUrl": "",
    "publicViewerUrl": "",
    "uploadUrl": "",
    "uploadToken": ""
  }
}
```

A missing setting uses its default. If the file is not valid JSON, for example because of a missing comma, all defaults
are used and the server log says so. Your file is not overwritten.

### General and Discord

| Setting | Meaning |
|---|---|
| `serverName` | Name shown in reports and Discord alerts, up to 100 characters |
| `discordWebhookUrl` | Discord webhook for lag alerts. Empty means no alerts. **Keep it secret:** anyone who has it can post in your channel |
| `discordAlertMention` | ID of a Discord role to ping, in quotes. Only used for severe lag, 100 ms per tick or more. Empty pings nobody |
| `discordAlertCooldownMinutes` | Minimum minutes between Discord alerts, 0 to 1440 |

### Scans

A server has 50 ms for each tick. Above that, it drops below 20 TPS.

| Setting | Meaning |
|---|---|
| `thresholdMs` | Average milliseconds per tick, over the last 100 ticks, that counts as lag, 1 to 10000 |
| `sustainedSeconds` | How long the lag must last before an automatic scan starts, 1 to 3600 |
| `autoSeconds` | Length of an automatic scan, 1 to 60 |
| `autoMinTicks` | An automatic scan continues until it has measured this many ticks, 1 to 1200 |
| `alertCooldownSeconds` | Minimum seconds between automatic scans, 0 to 86400. The tick time must also first drop below 80% of `thresholdMs` |
| `startupGraceSeconds` | Ignores lag for this long after the server starts, 0 to 3600 |
| `scanSeconds` | Length of a claim scan, 1 to 60 |
| `scanCooldownSeconds` | Wait between claim scans, shared with your team, 0 to 86400 |

### Dashboard and sharing (`webUi`)

| Setting | Meaning |
|---|---|
| `enabled` | Set to `false` to turn the dashboard off |
| `bindHost` | Address the dashboard listens on. `127.0.0.1` means only the server machine itself can open it |
| `port` | Port of the dashboard. It must be different from your Minecraft port |
| `publicBaseUrl` | Address used in chat links if you put the dashboard behind your own domain. Empty uses `bindHost` and `port` |
| `publicViewerUrl` | Address of your own online report viewer. Empty disables online sharing |
| `uploadUrl` | Upload address of that viewer. Set both this and `publicViewerUrl`, or neither |
| `uploadToken` | Secret for uploading to that viewer |

### Example: Discord alerts

In Discord, open **Edit Channel > Integrations > Webhooks**, create a webhook and copy its URL. Change these settings
in the file and leave the rest as it is:

```json
{
  "serverName": "My Server",
  "discordWebhookUrl": "https://discord.com/api/webhooks/123456789012345678/your-webhook-token",
  "discordAlertMention": "123456789012345678"
}
```

Restart the server and run `/lagwatch testalert`. The test never pings the role.

### Example: online sharing

First deploy your own [Vercel viewer](#sharing-reports-with-the-vercel-viewer). Then change these settings inside `webUi`
and leave the rest as it is:

```json
{
  "webUi": {
    "publicViewerUrl": "https://lagwatch.example.com",
    "uploadUrl": "https://lagwatch.example.com/api/reports",
    "uploadToken": "the same value as UPLOAD_TOKEN on Vercel"
  }
}
```

Restart the server and run a scan. The chat now shows an **Open report** link.

## Dashboard

- **Simple view:** what to fix first, and lag by team and by mod.
- **Technical view:** tick time, memory, a timeline, ME networks and every measured source.
- **Downloads:** each saved report as JSON or Markdown.

On the server machine itself, open `http://127.0.0.1:8790`. If the server runs elsewhere and you have SSH access, run this
on your own computer and then open the same address there:

```sh
ssh -L 8790:127.0.0.1:8790 user@your-server
```

**The dashboard has no login.** Anyone who can reach it sees every saved report, including player names and coordinates.
Do not open its port to the internet. For access through a domain, use a reverse proxy with a password, keep the dashboard
at the root of that domain, and set `publicBaseUrl` to its address.

## Sharing reports with the Vercel viewer

The [`web/`](web) folder is the same dashboard as a site you can host on Vercel, plus a small API that stores uploaded
reports. Every shared report gets its own link: `https://<your-viewer>/r/<id>`. This is optional and off by default.

With Vercel CLI 50.20.0 or newer:

```sh
cd web
vercel link
vercel blob create-store lagwatch-reports --access private --yes
vercel env add UPLOAD_TOKEN production
vercel --prod
```

`UPLOAD_TOKEN` is a secret you choose. **Without it, anyone can upload to your store.** Then
[connect your server](#example-online-sharing). [web/README.md](web/README.md) covers the API, deleting reports and
privacy.

You can also drop a report `.json` on the viewer. That file stays in your browser.

## Reports and privacy

- Every scan is saved as JSON and Markdown in `<world>/data/betterlagwatch/reports`. **Old reports are never deleted
  automatically.** The dashboard lists the newest 500.
- By default nothing leaves your server.
- With a Discord webhook, automatic alerts send the top causes with owner or team names and coordinates to that channel.
- With online sharing, claim scans, world scans and the reports behind Discord alerts are uploaded. Anyone with a report
  link can read that report. See [web/README.md](web/README.md) to host your own viewer.

## Good to know

- A scan names block entities, entities, AE2 networks and Integrated Dynamics parts. Other work, such as world generation,
  counts towards the total tick time but is not listed as a source.
- Only one scan runs at a time.
- Chat commands forget your claim scan when you log out, and every scan when the server restarts. The saved files and the
  dashboard keep them.

## Building from source

You need Java 21.

```sh
git clone https://github.com/sennecools/Better-LagWatch.git
cd Better-LagWatch
./gradlew build
```

On Windows, use `.\gradlew.bat build`. This also runs the tests. The jar ends up in `build/libs`. Use the one without
`-sources` in its name.

The built dashboard is already included. If you changed something in `web/`, rebuild it with Node 22 before you build the
mod:

```sh
cd web
npm ci
npm run typecheck
npm run build
npm run sync
```

### Releasing

Pushing a tag that starts with `v`, such as `v1.0.0`, builds the mod and publishes the jar as a GitHub release. The tag
does not change the version of the mod, so first set the same number as `mod_version` in `gradle.properties` and as
`version` in `src/main/resources/META-INF/neoforge.mods.toml`.

## License

[MIT](LICENSE)

The bundled dashboard contains [React](https://github.com/facebook/react) (MIT), [Lucide](https://github.com/lucide-icons/lucide)
icons (ISC, partly MIT from Feather) and [Tailwind CSS](https://github.com/tailwindlabs/tailwindcss) (MIT).
