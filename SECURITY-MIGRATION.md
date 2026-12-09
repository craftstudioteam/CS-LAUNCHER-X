# Security and migration notes

This is a fresh repository history copied from the prior project. The previous repository remains separate and is not changed by this migration.

## Source and future builds

- The shared skin-signing private key and hardcoded service/API keys were removed from this source tree. Skin signing now uses a process-local key; cross-launcher skin signatures may no longer work.
- CS Friends, the remote server directory, chat image upload and Discord image upload are not configured in this source distribution. CurseForge and Controls Browser have no built-in API keys; users may configure their own through the app. A secure service design is required before restoring shared online features. Do not ship secret credentials in an APK: APKs can be inspected.
- The relay reads its friends-service key from the server environment (`CS_FRIENDS_ANON_KEY`), not from the repository. Do not commit server secrets.
- `.agents` and the committed debug keystore were removed. Future CI releases require a privately stored release-signing keystore and passwords in GitHub Actions secrets. A different signing key cannot update an installed app with the same application ID.
- The CI workflow currently retrieves its pinned payload from the previous private repository. It requires a narrowly scoped read-only `CS_PAYLOAD_REPO_TOKEN` Actions secret, plus release signing secrets. Without them future builds intentionally stop with a configuration error. The engine payload is separately pinned and verified.
- Secret scanning cannot prove that all possible secrets, embedded binary data, private information or incompatible licence terms are absent. Review source and binary dependencies, service policies, provenance and licences before changing repository visibility.

## Existing APK release

The APK copied from the previous repository is an **unchanged historical build** at the owner's explicit request. It predates this sanitization and contains previously embedded keys and signing material. It does **not** represent the sanitized source above. Keep it private, replace it with a rebuilt and reviewed APK before making releases public, and rotate affected credentials. Deleting them from new source or from a release does not revoke old copies.
