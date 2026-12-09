# Lyra Privacy Policy

**Effective date:** [PUBLICATION DATE]
**App:** Lyra — Bulgarian read-aloud book reader (Android, Google Play, package `bg.krasimira.reader`)

## 1. Who is responsible for the app

Lyra is developed and distributed by:

**[COMPANY LEGAL NAME]** (NTM PLATFORM)
Company ID (EIK): [EIK]
Registered address: [ADDRESS]
Privacy contact: office@ntmplatform.com
Website: https://ntmplatform.com

"We" in this policy means the company named above.

## 2. Summary

- Lyra **requires no sign-up** and has no user accounts.
- **We do not collect, receive or store** your books, texts, settings or personal data on our servers.
- The app has **no ads, no analytics and no tracking**.
- Your books and settings are stored **only on your phone**.
- The internet is used only for actions you choose: an online voice, a catalog download, or downloading a voice model or language data. In those cases data goes directly to the third-party service described in section 5.

## 3. Data the app processes on your device

| Data | Purpose | Where it is stored |
|---|---|---|
| Copies of the book files you add and the text extracted from them | Reading aloud | App storage on your phone |
| Listening position, speed, chosen voice, sleep timer, pronunciation dictionary, theme | Resuming where you left off | On your phone |
| Pre-generated audio for offline listening (cache) | Offline listening | On your phone; size is set in Settings |
| API keys for paid voice services (only if you enter them) | Access to the service you chose | On your phone, encrypted with Android Keystore |
| Read-only access to folders you pick | Suggesting new books from a watched folder | Permission kept by Android; files are copied only after you confirm |

Your original files are never modified. The app does not request access to contacts, location, camera, microphone or all files on your phone. Android Backup is disabled for the app.

## 4. Permissions

- **Internet** — only for the actions in section 5.
- **Notifications** — playback controls and a notice about new books in a watched folder. You can turn them off in Android settings.
- **Foreground service (media playback and data sync)** — so reading continues while the screen is locked and a started download can finish.

## 5. Third-party services the app connects to

Each service receives the technical data needed for the connection (such as your IP address and request details) and processes it under its own policy. We have no access to that data.

| When | Service | What is sent |
|---|---|---|
| You choose the voices "Kalina" or "Borislav" | Microsoft (read-aloud service) | The text of the passage being read |
| You choose Azure and enter your key | Microsoft Azure AI Speech | The passage text and your key |
| You choose Google Chirp 3 HD and enter your key | Google Cloud Text-to-Speech | The passage text and your key |
| You choose ElevenLabs and enter your key | ElevenLabs | The passage text and your key |
| You choose "Custom API" | The address you entered | The passage text and the credentials you entered |
| You choose "System voice" | Your phone's speech engine (e.g. Google) | Processed according to that engine's settings |
| You browse or download from Chitanka or another OPDS catalog | chitanka.info or the catalog you entered | Page and file requests |
| You confirm downloading the Piper or Coqui voice | Hugging Face / GitHub | Model download request |
| You confirm downloading OCR data | GitHub | Language data download request |

The **"Glas BG" voice runs entirely on your phone** and sends no text anywhere.

## 6. Legal basis and purpose

On-device processing is needed to provide the app's features at your request. A third-party service is contacted only after you select the related feature.

## 7. Retention

Data stays on your phone until you delete a book in the app, clear the app's data, or uninstall it. We keep no copies.

## 8. How to delete your data

- Delete a book: **⋮ → Delete from the app**.
- Delete everything: **Android Settings → Apps → Lyra → Storage → Clear data**, or uninstall the app.
- For data processed by a third-party service (section 5), contact that provider.

## 9. Security

Connections to third-party services are encrypted (HTTPS). API keys are stored encrypted with Android Keystore. App data is protected by Android's app sandbox.

## 10. Children

The app is not directed at children under 14, and we do not knowingly collect data from children.

## 11. Your rights

Under the GDPR you have the right of access, rectification, erasure, restriction, portability and objection. Because we store no data about you, most of these rights are exercised directly on your phone (section 8). For questions, write to the email in section 1. You may lodge a complaint with the Bulgarian Commission for Personal Data Protection (www.cpdp.bg).

## 12. Changes

We will update this page and its effective date when the policy changes, and announce material changes in the app.

## 13. Contact

[COMPANY LEGAL NAME], [ADDRESS], [EMAIL]
