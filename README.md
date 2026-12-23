# Baby GPT Voice (Android)

Android app scaffold with a blue orb interface, WebRTC voice connection, and a server-side short-lived token endpoint.

## Security first
This repository is currently **public**. Change it to **Private** in Settings before adding secrets or private project material. No OpenAI API key is stored in this repository.
Never put a long-lived OpenAI API key in the Android app or GitHub source.

## Setup
1. Deploy `server/` as a Node web service (Render blueprint is in `server/render.yaml`).
2. Add `OPENAI_API_KEY` as a secret environment variable in the hosting provider. Do not commit it.
3. Set the HTTPS endpoint ending in `/token` in `app/src/main/assets/config.js`.
4. Run the GitHub Actions workflow to build the debug APK.

## APK build
GitHub Actions builds a debug APK on pushes to main or manually from Actions > Build Baby GPT APK > Run workflow. Download the artifact named `BabyGPTVoice-debug-apk` from a completed run.

## Status / limitations
This is an initial implementation scaffold, not a tested release. The token server must be deployed and configured before voice calls work. Realtime model/session compatibility, Android microphone permission, audio routing, and interruption behavior must be tested on a physical device. The initial UI includes voice activity status and a stop control; interruption behavior is dependent on the Realtime session configuration and needs device validation.
