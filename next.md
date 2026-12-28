# Next

Open work, not started. Remove an item once it ships.

## Support emails: fix the attachment and the repeat reports (found 2026-12-28)

Nine "device doesn't appear" emails arrived in one day, all from 0.3.16 (vc25). Eight came from
one person (Xiaomi 24094RAD4C, Android 14, iPad sender) within about 15 minutes; one came from a
Samsung SM-X900 (Android 14, iPhone sender). The app never sends by itself: it opens a prefilled
email and the user presses Send.

### To do

1. **Find out why the log attachment fails, then fix it.** All nine emails had the log lines
   pasted into the body, which only happens when `launchWithAttachment` (`ui/SupportCard.kt`)
   fails. The exception text is cut off in the emails, so the cause is unknown. Reproduce on
   Android 14 with an email app installed. First suspect to check: `ACTION_SEND` combined with
   the `mailto:` selector.
2. **Keep our own error trace out of the pasted logs.** The failure is logged with its full stack
   trace under `AirplaySupport`, which counts as an app tag, so on the next try it fills the
   60-line tail (`SupportEmail.tailLines`). The newer key-event ring does not help: it keeps the
   trace too. Log the exception class and message on one line. Add a test.
3. **Answer repeat taps in the app.** When someone taps send again within a few minutes, show
   "We have your report, try these steps" with the network checks below, and still offer a way
   to send another email. We cannot know that the first email was really sent, so word it
   carefully.

### What the reports say about discovery

- **Xiaomi:** both services registered, and another responder on the phone's Wi-Fi was answering
  for our names, but there were 0 sender connections, also with PIN off. Likely the network
  (different Wi-Fi, guest network, hotspot, client isolation); not proven.
- **Samsung:** the log covers about 10 seconds after a fresh start. Both services were still
  "registering" and the fallback responder had not logged a Wi-Fi link. Probably written before
  Wi-Fi or discovery was ready; not proven.
- Network checks to suggest: same Wi-Fi and not a guest network, VPN off on the sender,
  AP/client isolation off in the router, restart Wi-Fi on both devices.
