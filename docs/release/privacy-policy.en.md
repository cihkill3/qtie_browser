# QTie Browser Privacy Policy

Effective date: 2026-12-08

QTie Browser ("the app") is a browser that shows web pages using Android System WebView. This document explains what information the app handles and where it is sent.

## 1. Summary

- The developer **does not collect** any information about you. The app has no developer-run server, no accounts, no analytics tools, no advertising SDKs and no automatic crash reporting.
- Your history, bookmarks, open tabs and settings are stored only on your device.
- Everything the app sends over the internet is listed in section 3. Most of it is the requests to the web sites you open.

## 2. Information stored on your device

The following stays in the app's storage and is not sent to the developer.

| Information | Description | How to delete |
|---|---|---|
| Browsing history | Addresses, titles and times of visited pages. Nothing is kept when "Save browsing history" is off | Settings > Privacy and protected connection > Clear browsing data (you choose what to delete), or "Clear data on exit" |
| Cookies, site storage, cache | Data that web sites store in WebView | Same as above. Per site: Settings > Advanced settings > Privacy and diagnostics > Site permissions and data |
| Open tab list | The addresses needed to restore your tabs on the next start. Not used when "Restore open tabs" is off | Close the tabs or turn the setting off |
| Bookmarks, local page items | Addresses and titles you saved | Delete them on their screens |
| Site icons | Copies of the icons that visited sites sent with their pages | Clear app data |
| Download list | File name, source address and time of downloaded files | Remove from the download list |
| Video positions | Per-address playback positions used to continue a video after a page is reloaded (ignored after 7 days) | Turn "Restore open tabs" off or clear app data |
| Settings, filter subscriptions, your rules, per-site settings, sites allowed to open pop-ups, sites opened over HTTP | Values you chose | Change them in settings, or clear app data |
| Crash report | Error details, app version, Android version and device model from an abnormal exit. Kept in one file on the device and **never sent automatically** | Settings > Advanced settings > Last crash report > Delete |

Pages opened in private tabs are not written to history, the restored tab list, the site icon store or the video position file. Files downloaded in a private tab remain on the device.

Clearing the app's data in Android settings, or uninstalling the app, removes all of the above.

## 3. What the app sends over the internet

| What | When | To whom | What is sent | How to turn it off |
|---|---|---|---|---|
| Web page requests | When you open an address or tap a link | The web sites you open and the servers their pages call | Ordinary web requests (address, cookies, browser information). By default the Do Not Track and Global Privacy Control signals are added | — |
| Search | When you run a search from the address bar | The search engine you chose (Google by default; DuckDuckGo, Bing, Brave, Startpage or Yandex) | Your search terms | Change the search engine |
| Search suggestions | **Off by default.** When on, while you type two or more characters in the address bar of a normal tab (never from private tabs) | The suggestion server of the chosen search engine (one of suggestqueries.google.com, api.bing.com, duckduckgo.com, search.brave.com, www.startpage.com, suggest.yandex.com) | The text you are typing | Settings > General > Search suggestions |
| Filter list updates | On first start, then at the chosen interval (24 hours by default) while the app is running, or when you tap "Update now" | The servers that host the enabled lists. The lists that are on by default come from ublockorigin.github.io, easylist.to, pgl.yoyo.org, filters.adtidy.org and cdn.jsdelivr.net. If you enable other lists, secure.fanboy.co.nz, easylist-downloads.adblockplus.org and raw.githubusercontent.com are also used, and any list address you add yourself is fetched from that address | An HTTPS request for the list file. No browsing history and no identifier is included; the request names only the app (QTieBrowser-FilterUpdate) as the requesting program. The server can see the connecting IP address | Turn lists off in Settings > Ad blocking > Filter lists |
| Safe Browsing | **On by default.** When pages are opened | Google (a feature of Android System WebView) | The information WebView needs to check whether a site is dangerous. Handling follows Google's policies | Settings > Privacy and protected connection > Safe Browsing |
| DNS encryption and connection protection | **Off by default.** When on, when connecting to the sites it applies to | The secure DNS server you chose (Google dns.google, Cloudflare cloudflare-dns.com, Quad9 dns.quad9.net, AdGuard dns.adguard-dns.com, or an address you enter) | The domain names of the sites being connected to (encrypted with HTTPS) | Set protection to "Off" |
| Your own proxy server | Only when you set the protection method to "My proxy server" | The proxy server you entered | The connections to the sites it applies to | Change the method or turn protection off |
| Downloads | When you tap a file link or confirm a download | The site that hosts the file | That site's cookies, the referring page address and browser information | — |
| Image preview | When you long-press an image in a normal tab to open the menu | The server that hosts the image | A request for the image | — (not requested in private tabs) |
| Search image | When you choose "Search image" in the long-press menu | Google Lens, Bing or Yandex, depending on your search engine | The address of the image | Do not use the menu item |

The app does not send addresses to any icon service to obtain site icons. Ad and tracker blocking decisions are made on the device, and blocked addresses are not sent anywhere.

## 4. When data goes to other apps or services

These happen only when you start them yourself.

- **Share, open in another app:** the address or text is handed to the app you pick.
- **Backup export and sending:** settings, bookmarks, local page items, site policies and filter subscriptions are saved to a file at the location you pick, or, when you tap "Send backup", that file is handed to the app you pick. History, open tabs, cookies and private tab data are not included. Where the file is kept is up to you.
- **Sharing the crash report:** when you tap "Share", the report text is handed to the app you pick.
- **File upload:** when you pick a file or take a photo with a camera app for a web page, only the chosen file is given to that page.

**Android auto backup:** if Android backup is enabled on your device, Android may include the app's settings file (search engine, screen layout, filter subscriptions, your rules, per-site settings, the lists of sites allowed to open pop-ups and sites opened over HTTP, whether protection is on and its mode, and similar), your bookmarks and your local page items in the backup of your Google account or in the data moved to a new device. History, open tabs and cookies are not included. The proxy server address, the custom DNS address and the site list you entered for protection are not included either. This backup is performed by the Android system and the developer has no access to it. You can turn it off in the device's backup settings.

## 5. Permissions

- The only permissions the app uses are internet access and network state.
- The app does not request location, camera, microphone, contacts, storage or notification permissions. Requests from web sites for location, camera or microphone are denied.

## 6. Third-party services

The web sites you open, the search engine you chose, the servers hosting filter lists, the secure DNS servers and Google Safe Browsing handle requests under their own privacy policies. The developer has no agreement with them to exchange user information and receives nothing from them.

## 7. Children

The app is not directed at children and collects personal information from no one.

## 8. Deletion and contact

The developer holds no information about you, so there is nothing to request deletion of. Information on your device can be deleted by you as described in section 2.

Contact: <https://github.com/cihkill3/qtie_browser/issues> (developer: cihkill)

The issue tracker above is public. Please do not post personal information there.

## 9. Changes

If the app's behaviour changes and this document is updated, the new version is posted on this page with a new effective date. The app is open source (GPL-3.0).
