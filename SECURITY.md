# Security Policy

## Supported Versions

Security fixes are released on the latest minor version line.

| Version | Supported |
| --- | --- |
| 3.x | Yes |
| < 3.0 | No |

## Reporting a Vulnerability

**Please do not report security vulnerabilities through public GitHub issues.**

Instead, report them privately using GitHub Security Advisories:

- Open a private report at: https://github.com/gondhijagapathi/ImmichTV/security/advisories/new

Please include as much of the following as you can:

- A clear description of the vulnerability and potential impact.
- Steps to reproduce (including ImmichTV version, Android TV / Fire OS version, and relevant settings).
- Any proof-of-concept details or suggested fixes.

You can expect an acknowledgement within 7 days and coordinated disclosure once a fix is ready.

## Security Scope & Design

Security reports are especially welcome for:

- **Credential & PIN storage:** AES-256-GCM encryption via Android Keystore, DataStore serialization, backup exclusion, and salted PBKDF2-HMAC-SHA256 PIN verification.
- **Header & redirect isolation:** Ensuring `Authorization`, `x-api-key`, and custom reverse-proxy headers are never leaked to cross-origin URLs or redirects.
- **Local QR phone pairing:** Token/code generation, brute-force rate limiting, LAN binding, and session expiration in the temporary pairing HTTP server.
- **PIN-locked profiles & Android TV screensaver (`DreamService`):** Ensuring PIN-locked profile media is never exposed on the screensaver without explicit opt-in and that caches are cleared on sign-out/profile removal.
- **Release integrity:** Signing verification and update-check URL sanitization.

### Out of scope

- Plaintext `http://` traffic on a local network: ImmichTV intentionally allows `http://` for LAN-only self-hosted servers and trusts user-installed CA certificates on the TV. Use `https://` whenever reaching your Immich server over the internet or untrusted networks.
- Physical access to a TV where a profile has no PIN configured (or where the user explicitly opted into displaying a PIN-locked profile on the screensaver).
