# Security

SyncDecK works only inside your own Wi-Fi. There is no server and no account.

- Devices pair once with a 6-digit code. After that each side keeps a random token and sends it with every request.
- Each paired device has an access level (Full, Files only, View only) that you can change at any time.
- A device that asks to pair too often, or guesses the code, is locked out for 10 minutes.
- Traffic is plain HTTP inside your Wi-Fi, so use SyncDecK on Wi-Fi you trust. Encrypting it is planned.
- Guest links expire and can be used only for what you chose to share.
- The apps check the SHA-256 of an update before installing it.

## Report a problem

Please open a **private** report: go to the *Security* tab of this repository and choose *Report a vulnerability*.
If that is not available, open an issue that says only "security report" and the owner will contact you.
Do not post details of a weakness in a public issue.
