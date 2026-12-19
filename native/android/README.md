# MyStore local LAN foundation

The Android Owner device runs a foreground service and advertises the local service over Android Network Service Discovery (NSD).

- Capacitor plugin: `LocalStoreBridge.startOwnerService()` / `stopOwnerService()`
- Discovery: employee devices search for `MyStore-Owner` on `_mystore._tcp.`.
- Health endpoint: `GET http://<owner-phone-ip>:18765/health`.
- The health endpoint returns service readiness only. Unsupported methods and paths return 404.
- A persistent Android notification indicates that the local service is active.
- Employee NSD discovery acquires a Wi-Fi multicast lock while searching, then releases it on success, timeout, or discovery failure.

## Important scope boundary

This is still the LAN transport foundation, not the completed owner-only data system. It does **not** yet provide catalog/snapshot APIs, authenticated employee pairing, transaction ingestion, durable offline queue delivery, or Owner-side stock commit/idempotency. Operational data remains in the existing app storage and sync flow. Do not remove the existing database or cloud sync until the replacement is implemented, migrated, and verified end-to-end.
