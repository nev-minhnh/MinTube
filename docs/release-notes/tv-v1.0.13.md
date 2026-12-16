MinTube TV 1.0.13 keeps videos playing when one route to YouTube's video servers is down, and brings the player and network library updates from MinTube 1.0.15.

## Fixed

- **Playback no longer fails when one server address is unreachable.** A single dead address (often a broken IPv6 route) could use up the whole connection time, and after a few such failures playback stopped with error 2002. MinTube TV now tries IPv6 and IPv4 at the same time and keeps whichever connects first.
- **SponsorBlock choices survive a playback recovery.** Segments you had cancelled or seeked back into stay that way when playback recovers by reloading the video.

## Changed

- **Media3 1.11.1** (was 1.10.1) and **OkHttp 5.4.0** (was 4.12.0).
- **More detail in diagnostic reports**: IPv4/IPv6 per connection, seeks, dropped video frames, frame timing and audio underruns.

MinTube TV is part of MinTube, a fork of Litube 4.0.0 by HydeYYHH, licensed under GPL-3.0.
