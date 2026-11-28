# Stop Roblox

A parent/child app that controls Roblox on children's phones: **Blocked**, **Allowed**, or a **Timer** (e.g. 30 minutes, then Roblox is closed).

## How it works
- The parent app creates a family; each child phone joins with a short code.
- On the child phone an Accessibility service notices when `com.roblox.*` is on screen and sends the phone back to the home screen when it is not allowed. Play time is counted only while Roblox is actually on screen.
- Rules sync through Firebase (Firestore), so the parent can change them from anywhere. The child phone keeps working offline with the last rule.
- Device admin prevents uninstalling; the app's own settings/uninstall pages are guarded by a parent PIN.

## One-time Firebase setup
1. Create a Firebase project, add Firestore (production mode) and enable **Authentication → Anonymous**.
2. Register an Android app with package `dev.ehssan.stoproblox`.
3. Put the Web API key, App ID and Project ID into `Cloud.kt`.
4. Paste `firebase/firestore.rules` into Firestore → Rules → Publish.
