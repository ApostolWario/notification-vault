# Memoria del proyecto

- 2026-12-21: Arquitectura objetivo en 2 apps: Cliente (origen/captura de notificaciones) y Servidor (recepción, almacenamiento y UI actual de NotiVault).
- 2026-12-21: Transporte híbrido: Wi-Fi/LAN preferido (para evitar datos móviles) con fallback automático a Tailnet (Tailscale) cuando no estén en la misma LAN, con cifrado E2E en el protocolo.
- 2026-12-21: Alcance completo decidido: notificaciones, imágenes adjuntas, iconos de apps y toasts.
- 2026-12-21: Las reglas por app se evalúan únicamente en el Servidor.
- 2026-12-21: Estructura multimódulo implementada en este repo (Opción A): `:shared` (módulo `java-library` puro sin dependencias externas: protocolo, AES-256-GCM E2E, `PairingConfig` `NV1:...`, `SimpleJson`, DTOs, detección LAN/Tailnet), `:app` como Servidor (`com.zygisk_enc.notivault`, BD Room v15 con `MIGRATION_14_15`, `VaultServerService` + `VaultHttpServer` + mDNS `_notivault._tcp.` + `RemoteIngestProcessor` + `ServerSettingsActivity`) y `:client` como Cliente (`com.zygisk_enc.notivault.client`, captura de notificaciones/imágenes/toasts, cola Room `OutboxDatabase`, `LanDiscoveryManager` + `TransportRouter` LAN→Tailnet + `ClientSyncEngine` con política opcional de imágenes solo en Wi-Fi/LAN).
- 2026-12-21: Toolchain ajustada a AGP 8.7.2 + Gradle 8.10.2 + Java 17 (compatible con el OpenJDK 17 local y GitHub Actions) y workflow `.github/workflows/build-apks.yml` para compilar tests y publicar ambos APKs (Server y Client) en GitHub Releases.
