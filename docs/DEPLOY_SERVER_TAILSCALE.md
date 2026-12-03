# Deploy Agy Bot on Linux with Tailscale Serve

Use a regular Linux account with Node.js 22.13 or newer. The commands below assume the checkout is at `~/agy-bot` and Node is at `/usr/bin/node`. Use `command -v node` to check the path. For ACP turns, install and sign in to `agy` as this same user. Set `AGY_BOT_ACP_BIN` to its absolute path if systemd cannot find it.

## 1. Configure the service

Generate the API token and save it in a private environment file. Keep the file when updating the service so connected clients keep their token.

```sh
mkdir -p ~/.config/agy-bot ~/.config/systemd/user
umask 077
printf 'AGY_BOT_API_TOKEN=%s\n' "$(openssl rand -hex 32)" > ~/.config/agy-bot/server.env
chmod 600 ~/.config/agy-bot/server.env
```

To enable ntfy, enter your full HTTPS topic URL. Subscribe to the same topic on your phone. Set `AGY_BOT_NTFY_TOKEN` in the same file if the topic requires authentication. [ntfy publisher documentation](https://docs.ntfy.sh/publish/)

```sh
printf 'ntfy HTTPS topic URL: '
IFS= read -r agy_ntfy_url
printf 'AGY_BOT_NTFY_URL=%s\n' "$agy_ntfy_url" >> ~/.config/agy-bot/server.env
```

Save this as `~/.config/systemd/user/agy-bot.service`.

```ini
[Unit]
Description=Agy Bot sidecar

[Service]
WorkingDirectory=%h/agy-bot
EnvironmentFile=%h/.config/agy-bot/server.env
Environment=AGY_BOT_STANDALONE_PORT=8790
ExecStart=/usr/bin/node %h/agy-bot/sidecars/client/main.mjs
Restart=on-failure
RestartSec=3

[Install]
WantedBy=default.target
```

```sh
sudo loginctl enable-linger "$USER"
systemctl --user daemon-reload
systemctl --user enable --now agy-bot.service
curl --fail http://127.0.0.1:8790/api/health
```

## 2. Expose the loopback service to your tailnet

Join the server and phone to the same tailnet. Enable MagicDNS and HTTPS certificates when Serve prompts, then run the command again. [Tailscale Serve documentation](https://tailscale.com/docs/reference/tailscale-cli/serve)

```sh
sudo tailscale serve --bg --https=8790 http://127.0.0.1:8790
tailscale serve status
```

Use the HTTPS URL printed by Serve and the API token from `server.env` in the Android app. For the Web UI, open that URL with `?token=<your API token>` in your browser. The UI sends the token as a Bearer header for JSON requests. SSE, media, and avatars also support query-token authentication. Share the base URL separately from the token.

## 3. Manage notifications and inspect logs

`GET/PATCH /api/settings/notifications` supports `ntfyUrl`, `barkUrl`, `webhookUrl`, and `minRunMs`. The run completion threshold defaults to 8,000 ms. Set it to `0` for every completed run. Keep `AGY_BOT_NTFY_TOKEN`, `AGY_BOT_WEBHOOK_SECRET`, and URLs containing credentials in `server.env`. Set `AGY_BOT_BARK_URL` to the Bark device URL ending in the device key. The webhook sends its optional secret as a Bearer header. Notification destinations must resolve to public addresses by default. For a trusted private notification server, set `AGY_BOT_ALLOW_LOCAL_WEBHOOK=1`. [Bark POST documentation](https://github.com/Finb/Bark/blob/master/docs/en-us/tutorial.md)

ACP approvals expire after 10 minutes by default. Set `AGY_BOT_PERMISSION_TTL_MS` to change the interval in milliseconds.

```sh
systemctl --user restart agy-bot.service
journalctl --user -u agy-bot.service -f
```
