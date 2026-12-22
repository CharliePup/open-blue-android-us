# My IONIQ 5 for Mac

Desktop widgets (small, medium, large) with the same information as the Android widget, plus a small
menu bar app that signs in and fetches it. Needs macOS 14 or later. US Hyundai accounts only.

- **Read only.** `Client/Bluelink.swift` has no commands, and it reads Bluelink's stored status, so it never wakes the car.
- **Updates only when you click refresh**, because the ~30 calls a day are shared with the phone.
- The account stays in the app's Keychain item. The widget reads `~/Library/Application Support/My IONIQ 5/widget.json`,
  which has no account, VIN or location in it.

The "Build Mac app" workflow builds it: the newest one is `My-IONIQ-5-Mac.zip` on the `mac-build` branch. It isn't
notarized by Apple, so macOS asks once under System Settings > Privacy & Security.

To build it yourself: `brew install xcodegen && xcodegen generate`, then open `MyIoniq5.xcodeproj`.
