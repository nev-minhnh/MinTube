MinTube TV 1.0.14 keeps a video going when YouTube starts refusing it partway through, and says what to try when it cannot.

## Fixed

- **Videos no longer stop for good at about one minute on some networks.** When YouTube refused the usual stream at the start, MinTube TV could fall back to a stream that YouTube only serves for about the first minute, and playback ended there. MinTube TV now fetches fresh links again whenever playback had been running normally for at least 30 seconds before a refusal. A refusal that repeats straight away still stops, so this cannot loop.
- **A clearer message when YouTube keeps refusing.** If every refresh is refused, the error now says YouTube wants verification for this network or session and suggests checking the network or proxy and the account sign-in.

## Changed

- **Diagnostic reports explain refusals**: which YouTube clients were tried and why each was refused, and the playback position of every refusal.

MinTube TV is part of MinTube, a fork of Litube 4.0.0 by HydeYYHH, licensed under GPL-3.0.
