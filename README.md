# TV Home

A custom home screen for an Android 9 TV (built for a 512 MB MediaTek/MStar set), with a phone remote built in.

- Six layouts: 3D carousel (default), Cinema, Neon city, Glass dock, Magazine, Orbit (apps as planets on a 360° ring)
- Seven themes, photo slideshow with credits, aerial-video or photo screensaver, weather (Open-Meteo)
- Phone remote served by the TV on port 8765 (PIN protected): swipe pad, pointer mode, scrolling, typing, apps, every setting
- Fast key injection through a small helper started with the TV's own adb (`app_process`, like scrcpy)
- Phone-to-TV screen mirroring receiver on port 8770 (H.264 + PCM, audio synced to video)
- Family controls, sleep timer, bedtime off, volume limit, ad-blocking DNS switch

Photos and videos live on the TV under `Android/data/com.shabbir.tvhome/files/`. The Neon city logo (`assets/logo.png`) is not included.

Fonts: Bebas Neue, Cormorant Garamond, Inter, Playfair Display, Space Grotesk, all under the SIL Open Font License (Google Fonts).

Build: `gradle assembleDebug` (AGP 8.9.1, Kotlin 2.3.21, JDK 17+). Companion phone app: [tv-remote-phone](https://github.com/shbhussain72-cell/tv-remote-phone).
