# MyStore local LAN foundation

This first native increment adds an Android foreground service and a small HTTP health endpoint on TCP port 18765.

- Capacitor plugin: `LocalStoreBridge.startOwnerService()` / `stopOwnerService()`
- Health response: `GET http://<owner-phone-ip>:18765/health` (the current foundation responds to any request with a JSON readiness marker).
- A persistent Android notification indicates that the local service is active.

This is deliberately only the native service foundation. It does not yet publish/discover the Owner phone, expose catalog or transaction APIs, authenticate employee devices, or move operational data out of Supabase/local browser storage. Existing sync remains untouched until the complete LAN flow is implemented and tested.
