# AGENTS.md — XploitMusic

Reglas obligatorias para cualquier agente que trabaje en este repo.

1. No hacer commit ni push sin petición explícita del usuario.
2. Cambios mínimos: no reformatear, renombrar ni refactorizar por gusto.
3. Zonas sensibles: reproducción (playInternal, togglePlayPause, reanudación por red, reconexión, reintentos DNS), notificaciones/servicio (XploitMediaService, XploitMediaNotificationProvider, NotificationForwardingPlayer), red (RED_ESTADO, validatedNetworks, callbacks de ConnectivityManager), y lyrics/DNS/hosts/Piped/Invidious/getValidSavedPosition. En estas zonas, detente y reporta antes de tocar.
4. PlayerViewModelRetryTest.kt es archivo protegido.
5. Prohibido advanceUntilIdle(). Solo advanceTimeBy(ms) con el tiempo exacto.
6. No modificar aserciones para hacer pasar un test. No borrar pruebas sin aprobación. Si algo falla, reportar el error exacto y detenerse.
7. Cierre de sub-fase: .\gradlew.bat testDebugUnitTest --rerun, con tabla clase | pasados | fallos | omitidos y suma comparada con el total de Gradle.
8. Nada de "funciona" sin evidencia (XML, log o salida de comando).
9. git add siempre por nombre de archivo. Nunca git add . ni -A.
10. Archivos que nunca se commitean: test_*.txt, build_error*.txt, backup_*.patch, notif_dump.txt, .artifacts/.
11. Trailer de commit: el modelo que hace el cambio debe declarar su nombre real en el trailer Co-Authored-By. No atribuir el trabajo a otro modelo.
12. Una sub-fase a la vez. Terminar con reporte y esperar revisión.
