# JaBook Privacy Policy

Effective December 25, 2026.

JaBook is a free, open-source audiobook player. It is developed by GoSayram and Jabook Contributors (“the developer”). This policy explains which data stays on your device, which data leaves it, who receives it and why, and how you control it.

## In short

- JaBook has no accounts of its own and no server that collects your library or listening history.
- There are no ads, the advertising ID is not used, and data is not sold.
- Your books, progress, bookmarks, notes and statistics are stored on your device.
- You can turn off crash reports and pseudonymous usage statistics: Settings → About → Send diagnostics.
- When you download torrents, other participants can see your IP address. This is how BitTorrent works.

## Stored on your device

- Library: titles, authors, covers, file paths, favorites.
- Progress, bookmarks, voice and text notes, listening statistics.
- Settings, mirror list, search history, topic index, download state.
- Your RuTracker login and password, if you signed in, and session cookies. These are encrypted.
- Logs and the last crash report.

The developer has no access to this data.

## What is sent, and where

Any server the app contacts sees your IP address and technical request data. Each service has its own privacy policy.

- RuTracker and the mirrors you choose: search queries, opened topics and, when you sign in, your login and password. The password is sent only there.
- Cover search (Open Library, Google Books, Apple iTunes, author.today, knigavuhe.org): the title and author of a book without a cover. Images are loaded from the sites that host them.
- GitHub: downloads of the prepared topic index and cover catalog. None of your data is uploaded.
- Google Public DNS (dns.google): the names of the sites the app contacts, to find their addresses.
- BitTorrent: trackers and other participants see your IP address, port and which torrent you download or seed. You can limit or turn off seeding in the download settings.

## Diagnostics

Release builds include Firebase Crashlytics and Google Analytics for Firebase (Google). They help find crashes and show which devices the app runs on.

- Crash report: error description, device model, Android and app versions, memory and player state, recent technical events, request addresses without parameters, a random installation ID.
- Analytics: automatic events (first open, session, update), device model, language, approximate country, a random installation ID.
- The book title, its ID and the folder path are deliberately not added to reports. The text of a system error may sometimes contain a file name.
- The advertising ID is not collected and ad personalization is off.

To turn it off: Settings → About → Send diagnostics. Unsent reports are then deleted. The change takes full effect after you restart the app.

Crashlytics keeps reports for 90 days. How long analytics data is kept is limited by the Google Analytics settings. More: https://firebase.google.com/support/privacy

## Permissions

- Audio and files: find and play your books, save downloads.
- Microphone: voice notes for bookmarks and the audio visualizer. Requested only when you turn these on. Recordings stay on the device.
- Phone state: pause the book during a call. The app does not read numbers or call content.
- Notifications: player controls and download progress.
- Local network: find torrent participants in your network.

You can revoke any permission in Android settings. Other features keep working.

## Backups

- If Android backup is on, the system may save app settings and some files, including voice notes, to your Google account. The RuTracker password and cookies are excluded.
- You create the export file yourself and decide where to keep it. It is not encrypted. It does not contain your password.
- A log is sent to the developer only if you tap Share yourself. Review it before sending.

## Security

The password and cookies are encrypted with a key protected by the Android Keystore. Sites and services are opened over HTTPS; some torrent trackers use unprotected HTTP. No system is completely secure, so use a separate password for RuTracker.

## Deleting your data

- A book, bookmark or download: in the app itself.
- Sign-in data: sign out in the settings.
- Everything: clear JaBook data in Android settings or uninstall the app. If Android offers to keep app data, decline. Downloaded books may remain in the download folder.
- The cloud copy: in the backup settings of your Google account.

## Your rights

The law of your country may give you the right to learn which data about you is processed, get a copy, correct or delete it, object to processing and complain to a supervisory authority. Diagnostics are processed to fix errors, and you can opt out at any time. Diagnostic data is processed by Google, including on servers outside your country.

The developer does not have your name, email or account, so it is not always possible to find your particular reports.

## Children

JaBook is not intended for children under 13, and we do not knowingly collect their data.

## Changes and contact

If data processing changes, we will update this text and the date at the top. The edit history is public in the project repository.

Questions and requests: https://github.com/Gosayram/jabook/issues or https://t.me/jabook_audiobook. GitHub issues are public, so do not include personal data.

© 2026 GoSayram and Jabook Contributors
