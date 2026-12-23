<!-- github-only -->
<div align="center">

# Better-LagWatch

**Find out what is lagging your NeoForge server, where it is and how to fix it.**

[![Minecraft version](https://img.shields.io/badge/minecraft-1.21.1-62B47A)](https://github.com/sennecools/Better-LagWatch)
[![Loader](https://img.shields.io/badge/loader-NeoForge-F16436)](https://github.com/sennecools/Better-LagWatch)
![Side](https://img.shields.io/badge/side-server--side-4FACFE)
[![License](https://img.shields.io/badge/license-MIT-lightgrey)](LICENSE)

</div>

<!-- /github-only -->
Better-LagWatch measures how much tick time each machine, entity and AE2 network costs. It lists the worst ones in chat
and on a local web dashboard, with coordinates and a suggested fix.

**Minecraft 1.21.1** · **NeoForge 21.1.234 or newer (21.1.x)** · **Java 21** · Server-side, no client install needed

## Features

- **World scan** for admins: every loaded dimension, ranked by cost, with teleport and highlight buttons.
- **Claim scan** for players: only shows lag inside land claimed by them or their team.
- **Automatic scan** when the server keeps lagging, with an optional Discord alert.
- **Web dashboard** with all saved reports. It runs inside the server; nothing else to install.
- **Heatmap overlay** in the world, for players who also have the mod on their client.
- **Low overhead:** machines and entities are only timed during a scan.

## Compatibility

| Where or what | Needed? | What it adds |
|---|---|---|
| Server | **Required** | Everything except the heatmap overlay |
| Client | Optional | The heatmap overlay. Players without the mod can still join |
| FTB Chunks + FTB Teams (2101.1 or newer) | Optional | Claim scans, team names and force-loaded chunks. **Without them, claim scans find nothing**; world scans still work |
| Applied Energistics 2 | Optional | Cost per ME network and device |
| Integrated Dynamics | Optional | Cost per network part |

## Installation

1. **Add the mod.** Stop the server and put the jar in its `mods` folder.
2. **Start the server.** This creates `config/betterlagwatch.json`. The defaults work, so you can leave it alone for now.
3. **Run your first scan.** Join as an operator and type `/lagwatch world`. After 8 seconds, type `/lagwatch top` to see
   the results.

## Commands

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

## Opening the dashboard

On the server machine itself, open `http://127.0.0.1:8790`. If the server runs elsewhere and you have SSH access, run this
on your own computer and then open the same address there:

```sh
ssh -L 8790:127.0.0.1:8790 user@your-server
```

**The dashboard has no login.** Anyone who can reach it sees every saved report, including player names and coordinates.
Do not open its port to the internet. For access through a domain, use a reverse proxy with a password, keep the dashboard
at the root of that domain, and set `publicBaseUrl` to its address.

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
- The heatmap is hidden behind walls, except for spectators.

## Building

You need Java 21.

```sh
./gradlew build
```

On Windows, use `.\gradlew.bat build`. The jar ends up in `build/libs`. Use the one without `-sources` in its name.

The built dashboard is already included. To change it, see [web/README.md](web/README.md).

## License

[MIT](LICENSE)

The bundled dashboard contains [React](https://github.com/facebook/react) (MIT), [Lucide](https://github.com/lucide-icons/lucide)
icons (ISC, partly MIT from Feather) and [Tailwind CSS](https://github.com/tailwindlabs/tailwindcss) (MIT).
