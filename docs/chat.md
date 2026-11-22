# Chat between the servers and Discord

As of 2026-11-22 · MirrorForge 0.5.0

Survival and mirror share their chat over MirrorLink. Every player name shows
the server it was written on, e.g. `<[Survival] Steve> hi`. Joins, leaves,
deaths, advancements, `/say` and `/me` are shared too. Optionally the chat of
both servers goes into a Discord channel, and what is written there shows up
in Minecraft as `<[Discord] name> text`.

Nothing is needed on the client.

## Settings

Both configs get a `chat` part on the next start: `config/mirrorlink.json`
on survival and `config/mirrorforge.json` on the mirror.

```json
"chat": {
  "sync": true,
  "serverName": "",
  "tagColor": "",
  "events": true,
  "discord": {
    "botToken": "",
    "channelId": "",
    "webhookUrl": "",
    "avatarUrl": "https://mc-heads.net/avatar/{uuid}"
  }
}
```

| Field        | Meaning                                                                                         |
|--------------|-------------------------------------------------------------------------------------------------|
| `sync`       | On by default. Off: this server neither sends its chat to the other one nor shows the other's.  |
| `serverName` | The tag in front of names. Empty = `Survival` or `Mirror`.                                      |
| `tagColor`   | A Minecraft color name (`green`, `aqua`, `gold`, …). Empty = green on survival, aqua on mirror. |
| `events`     | Also share joins, leaves, deaths and advancements.                                              |
| `discord`    | See below. Leave it empty on the server that doesn't run the Discord part.                      |

Changes take effect after a restart. `/mirror status` shows the chat sync and
the Discord state.

Tags are shown while `sync` is on or Discord is set up. Chat is not queued:
lines written while the other server is offline don't arrive later.

## Discord

Set Discord up on **one** server only. That server sends the chat of both
servers to Discord, as long as the link is connected. Survival is a good
choice, because it is the server that is online most of the time. If both
servers had it set up, every line would arrive twice.

### Discord to Minecraft and back (bot)

1. Open the [Discord Developer Portal](https://discord.com/developers/applications),
   click **New Application** and give it a name.
2. On the **Bot** page:
   - click **Reset Token** and copy the token into `botToken`;
   - turn on **Message Content Intent**. Without it the bot can't read
     messages, and the log says so.
3. On **OAuth2 → URL Generator**:
   - tick `bot`;
   - under the bot permissions, tick **View Channels**, **Send Messages** and
     **Read Message History**;
   - open the generated link and add the bot to your Discord server.
4. In Discord, turn on developer mode (Settings → Advanced). Then right click
   the channel, choose **Copy Channel ID**, and put the id into `channelId`.
5. Restart the server. The log shows `Discord bot connected as <name>`.

### Player names and heads (webhook, optional)

Without a webhook the bot writes every line itself, as
`**[Survival] Steve:** hi`. With a webhook, each line appears under the
player's own name with their head as the picture:

1. Open the channel settings, then **Integrations → Webhooks → New Webhook**.
2. Click **Copy Webhook URL** and put it into `webhookUrl`.

A webhook alone, without `botToken`, only sends to Discord; nothing comes
back into Minecraft.

`avatarUrl` is the picture service for player heads. `{uuid}` and `{name}`
are filled in for each player. Leave it empty to use no pictures.

### Good to know

- Nobody gets pinged from Minecraft: `@everyone` and mentions are not
  resolved in Discord.
- In Minecraft, Discord mentions, emoji and attachments are shown as plain
  text, e.g. `@Steve`, `:smile:` and `[image.png]`.
- Lines written within a short time are sent to Discord as one message,
  because Discord limits how many messages a bot may send.
- Keep the token and the webhook URL secret. Anyone who has them can post as
  the bot. They are never written to the log.
