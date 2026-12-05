# 집중 타이머 (timer-app branch)

A study timer whose hidden screen connects to SSTP servers (SoftEther / VPN Gate).

- Long-press the big clock to open the hidden "타이머 동기화" screen.
- VPN Gate: enter the server host (e.g. `public-vpn-123.opengw.net`, or `host:port`), id/password `vpn` / `vpn`, leave certificate check off.
- "자세한 설정" opens the full Open SSTP Client settings.

The VPN engine is [Open SSTP Client](https://github.com/kittoku/Open-SSTP-Client) by KOBAYASHI Ittoku, MIT License (see `LICENSE-open-sstp-client`).
The APK is built by GitHub Actions and pushed to the `timer-apk` branch.
