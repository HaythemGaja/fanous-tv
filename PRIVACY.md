# IPTV source data

Xtream credentials and configured feed addresses are sealed with Android Keystore. Catalogs and playback URLs are stored in the app’s private database. Watchlists, playback progress and restrictions stay on the TV. Android backup is disabled. Playback requests and playlist and guide downloads go to the configured provider and the stream and artwork hosts named by its catalog. HTTP providers transmit requests in plaintext.

The on-device history keeps a movie or parent series after playback finishes. With TMDB connected, For You requests recommendations for up to three watched TMDB titles. It sends individual public title IDs. Account-scoped JSON shelves and viewing history stay in app-private storage.

Discovery requests public charts and looks up movie and series metadata by media type and TMDB ID or title and release year. TMDB receives its own optional credential, saved on the TV with Android Keystore. JustWatch receives the selected language and country. The app sends IPTV account credentials only through the IPTV connection. Remote artwork is fetched from the relevant image server.

The optional weather and sports features use their own network connections. Fanous TV listens on no port and advertises nothing (.30: phone sync removed). The launcher does not contact a release server to check for updates.
