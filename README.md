# Video Shrinker

Simple Android app: pick videos, choose a quality level, and it re-encodes them to H.265
(using the phone's hardware encoder) into Movies/Compressed. Originals are never touched.

## Get the APK (no computer tools needed)

1. Create a free account at github.com and make a new repository.
2. Upload everything in this folder to it (including the hidden .github folder).
3. Open the repo's Actions tab. The "Build APK" workflow starts by itself (or press Run workflow).
4. When it finishes (about 3-5 minutes), open the run and download the VideoShrinker-apk artifact.
5. Unzip it, copy app-debug.apk to your phone, and install it (allow "install unknown apps").

If the build fails, open the failed step in the run and send the error text to Claude.
