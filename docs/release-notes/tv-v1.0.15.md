MinTube TV 1.0.15 brings the phone app's 1.0.17 changes to the TV app, together with the unreleased TV 1.0.14 playback fixes.

## Important: sign in again

MediaServiceCore v1.0.1 no longer supports the TV-code (device) sign-in, so **accounts signed in with an older version are signed out once after updating**, and the code-and-QR screen is gone. Sign-in now opens Google's own sign-in page on the TV: move with the remote and type with the on-screen keyboard. Only the YouTube session cookies are kept, encrypted on the device. If the page says to update Android System WebView, update it from the Play Store first.

## Fixed

- **View counts and upload dates are back on every card** with the app in Vietnamese or Indonesian.
- **History rows show the channel, views and date like other rows.**
- **Videos no longer stop for good at about one minute on some networks.** MinTube TV now fetches fresh links again whenever playback had been running normally for at least 30 seconds before YouTube refused it. A refusal that repeats straight away still stops, so this cannot loop.
- **A clearer message when YouTube keeps refusing**: the error says YouTube wants verification for this network or session.

## Changed

- **Exact ages read in the largest units**, for example "4 tháng 8 ngày trước" or "1 năm 4 ngày trước", when YouTube gives a real date.
- **Members-only videos are hidden** from Home, Subscriptions and Search; the channel page keeps them, tagged "Dành cho hội viên".
- **"Translate titles to English" is removed** from Settings > Content.
- **MediaServiceCore is now part of the MinTube source** (`msc/`, GPL-3.0).
- **Diagnostic reports explain refusals**: which YouTube clients were tried and why each was refused.

MinTube TV is built from the `tv` branch of MinTube, a fork of Litube 4.0.0 by HydeYYHH, licensed under GPL-3.0.
