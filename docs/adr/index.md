# Decisions

- [The app is the MCP client](0001-mcp-client-on-device.md) - Caboose connects to MCP servers itself; the gateway does not host them.
- [Approvals are the user's to set](0003-approvals-are-the-users-to-set.md) - Every tool may be always allowed, and auto mode grants every approval until the user turns it off.
- [The contract with a computer is written once](0007-the-contract-with-a-computer-is-written-once.md) - Written in Rust in the desktop project, generated for Kotlin and Swift, with vectors that all three test suites read.
- [No restricted Google scope with our client](0006-no-restricted-google-scope-with-our-client.md) - Gmail is added with an app password, and our client asks Google only for the files of the Drive backup.
- [Phone actions ask first](0002-phone-actions-ask-first.md) - Anything that touches the phone, sends or deletes is gated on the user's approval.
- [The iPhone app is native SwiftUI](0005-the-iphone-app-is-native-swiftui.md) - Swift and SwiftUI in `ios/`, sharing contracts, test vectors and docs with the Android app, not code.
- [Temporary chat uses an in-memory store](0004-temporary-chat-uses-an-in-memory-store.md) - A temporary chat runs against an in-memory database and cache folder and is lost on process death.
- [A report box is the only server](0008-a-report-box-is-the-only-server.md) - No server component, with one exception: a box that takes the sealed reports a person chose to send.
