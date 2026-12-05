# 공부 타이머 (study-timer branch)

A study timer with a hidden Tor connection (Orbot engine, BSD-3 license, https://github.com/guardianproject/orbot-android).

- Launcher shows a plain study timer. Long-press the big clock to open the hidden connection screen.
- Orbot's camouflage mode is on by default, so notifications and the VPN session show "공부 타이머".
- `study-timer.patch` is applied on top of Orbot commit `68a65ff7` by the GitHub Actions workflow, which pushes the APK to the `study-timer-apk` branch.
