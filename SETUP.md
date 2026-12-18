# Setting up Phone Inbox

Send files from a phone to a Windows PC over trusted home Wi-Fi. Use a browser or build the optional Android client for your own PC. There is no cloud relay, account, device discovery or per-file approval on the PC.

This is a source preview for technical users. Each household sets up a separate receiver. No preconfigured Android installer, private key or personal network profile is included.

## Windows setup

1. Use a trusted home network with a Private Windows profile, one private IPv4 address on a /24 subnet, a gateway and a stable adapter address. The default interface name is Wi-Fi. If yours differs, use the exact name from `Get-NetAdapter` with `-Adapter`. Reserve the PC's address in your router's DHCP settings for a stable bookmark.
2. Install Node.js 24 and Python 3.12 for Windows with Tk and pythonw. Both node.exe and python.exe must be on PATH. Keep Windows Script Host available for the network check.
3. In PowerShell, from this source directory, install the Python dependencies. Run the preflight check first.

   ```powershell
   python -m pip install -r requirements.txt
   .\install.ps1 -CheckOnly
   ```

4. Review the script before running it. If the port is occupied or reserved, choose another free TCP port below 49152 using `-Port` on both commands. To install with the defaults, run

   ```powershell
   .\install.ps1
   ```

The installer creates a per-user receiver under `%LOCALAPPDATA%\PhoneInbox`, a **Pair Phone** desktop shortcut and a shortcut that starts the receiver at sign-in. It generates a new local HTTPS certificate. It does not add trusted roots, change VPN settings or create firewall rules. If Windows blocks the connection, review whether a Private inbound rule limited to Node, the chosen port, the home interface and the home subnet is appropriate. Never forward a router port for this app.

## Send from a browser

Open **Pair Phone** on the PC. Wait for **Ready** and use the displayed address on your phone. A self-signed certificate may trigger a browser warning. Before pairing, verify the address and compare the certificate SHA-256 fingerprint against the PC. If you cannot verify it, stop and use the locally built Android client instead.

Enter the 12-digit code, or scan the one-use QR on a trusted connection. The code expires in 15 minutes. Do not share the code, QR or a screenshot of the pairing window. Bookmark the clean address after pairing. **Choose files** starts sending immediately after selection. Keep the page open until the results appear.

## Optional Android app

Use Android 8 or later. First install the Windows receiver. Install Android Studio with its bundled Java runtime at the default Windows location, Android SDK platform 36 and build tools 36.0.0. Set ANDROID_HOME if the SDK is outside the usual location. Then run

```powershell
python android\build.py
```

Install your own `%LOCALAPPDATA%\PhoneInbox\PhoneInbox.apk` on your phone. Enter a fresh code from **Pair Phone**. You can select files in the app or use **Share → Phone Inbox → Send to PC** from any app that shares file attachments.

This build trusts the receiver's public certificate and embeds its local address. Rebuild if either changes. The certificate lasts three years. The signing key and password stay in `%LOCALAPPDATA%\PhoneInboxSigning`. Keep these private and backed up to sign compatible updates.

## Limits and removal

- Received files go directly to the Windows Downloads folder. Existing files keep their names and duplicates get numbered suffixes. The receiver does not list, serve or open uploads.
- All file types are accepted, including programs. Only pair devices you trust. Check files before opening them. Keep 1 GiB free beyond the transfer size. The limit is 10 GB per file. Use Windows-compatible names up to 240 characters.
- The PC must stay awake and signed in. VPNs on both ends must permit local traffic. Changes to the home network, gateway, address or adapter can stop the receiver. Check the pairing window for status.
- Pairing lasts up to 400 days. **Forget all devices** revokes all sessions. **Remove Phone Inbox** removes the receiver and shortcuts, keeping Downloads and the separate signing directory. Uninstall the phone app separately.

## Source hygiene

Publish only source files. Keep the two local application directories, compiled Android packages, network configuration, pairing data, keys and screenshots out of version control. The ignore file is a safeguard. Review every staged file before pushing.
