# CS Relay: account-linked subdomain locks

The relay serves legacy host TCP, Minecraft guest TCP, and a certificate-pinned TLS account-control protocol on the same assigned port (production: 19100). Legacy clients can still host unlocked names, but cannot claim locked names. Exactly one name can be locked per CS account; changing a lock atomically releases the old name. Stop hosting before changing or unlocking a currently active name. A non-owner gets `subdomain already in use` rather than a suffix. Unlocked concurrent names retain the existing numeric-suffix behavior.

## Operational requirements

- The Node adapter starts `csrelay-linux-amd64` or `csrelay-linux-arm64`. It reads `.env` as before. Never commit `.env`.
- Place the deployment's matching `relay-tls-cert.pem` and **private** `relay-tls-key.pem` beside the executable, with key access restricted to the process owner. The launcher pins the certificate SHA-256; replacing it requires coordinating an APK update. The certificate is valid from 2024-01-01 through 2036-01-01 UTC.
- The lock database is `relay-locks.json`, mode 0600, written by atomic same-directory rename. Back it up securely together with the TLS key/certificate before migrations. A missing or lost database cannot restore locks; malformed data causes startup to fail rather than silently unlock names. Do not run multiple server processes against the same database.
- Restart the panel process after installing binaries/certificates. Existing active worlds disconnect on restart. Keep the prior binaries for rollback. Rolling back to the old unauthenticated binary removes lock enforcement, so locked names are not protected during rollback.
- CS account sessions are submitted only via TLS pinned to the relay certificate; the relay validates them over HTTPS using the existing account backend's `cs_sync` RPC. Tokens are not written to the lock database or intentionally logged. This makes the relay operator a trusted party for these sessions. The RPC refreshes account presence; launcher sync subsequently refreshes it again. No owner credentials are used to authenticate Minecraft players.
- Host-to-relay connections for signed-in accounts use the pinned TLS bridge; guests and legacy clients still use the existing plaintext protocol. TLS does not add Minecraft account authentication or privacy to guest connections.
- Public account registration means abuse/name squatting is still possible; implement moderation, backups and quotas before relying on this as a high-value identity service.

Run `go test -race ./...` and `go vet ./...` in this directory. The integration tests use a temporary test certificate and mock account verifier; they never require the production private key.
