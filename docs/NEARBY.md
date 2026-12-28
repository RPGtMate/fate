# The native part for phones nearby

`android/app/src/main/java/com/sonder/fate_core/nearby/`, a Capacitor plugin with the name `Nearby`. An extension gets it with `host.native('Nearby')`; it is undefined on the web, on an iPhone and in an app without this part. `src/net/plugin.ts` of the extension [`rpgtmate@multiplayer`](https://github.com/Stanislavsonder/fate-mods/tree/main/extensions/rpgtmate@multiplayer) has its types and is the only code that uses it.

- `start({ medium, name, visible })`, `stop({ medium })`, `connect({ medium, id })`, `accept({ medium, id })`, `reject({ medium, id })`, `disconnect({ medium, id })`, with `medium` `wifi` or `bluetooth`.
- `send({ medium, id, text })`: up to 24 KB. Check what comes in: it was written by another phone.
- One event, `event`, with the `type` `state`, `found`, `lost`, `request`, `calling`, `connected`, `disconnected` or `message`. Messages arrive in the order they were sent.

Wi-Fi: mDNS service `_fatetable._tcp`, then TCP with our own encryption (`SecureChannel.java`: P-256, AES-256-GCM). A hidden phone does not announce itself and opens no port; it can still find and call others.
Bluetooth: Google Nearby Connections in low-power mode. Needs Google Play services.
Both people see the same four digits and both must accept. Nothing is on until the user turns it on, and it is off again after a restart.
