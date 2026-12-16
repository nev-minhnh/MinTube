MinTube TV 1.0.16 brings the phone app's 1.0.18 playback fixes to the TV app.

## Fixed

- **Videos stopping about one minute in (HTTP 403) on some networks.** On those networks YouTube serves only about the first minute of a direct link. MinTube TV now switches to the HLS stream issued for the same video, at the same position, and starts the next videos on HLS for a while. HLS goes up to 1080p with AAC sound.
- **Sound ahead of the picture after seeking or after a SponsorBlock skip (candidate fix).** MinTube TV goes back to the standard Media3 audio renderer. Diagnostic logs now record when sound and picture restart after every seek.

MinTube TV is built from the `tv` branch of MinTube, a fork of Litube 4.0.0 by HydeYYHH, licensed under GPL-3.0.
