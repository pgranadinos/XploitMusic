# Estado del proyecto XploitMusic

## Proyecto
App Android de streaming basada en YouTube Music. Kotlin, Jetpack Compose, Hilt, Room, Media3, NewPipeExtractor. Dispositivo de prueba: Samsung SM-S918B, Android 16.

Ramas:
- `fix/json-malformado-fatal`: rama anterior. Último push verificado: `f665292`. Contiene también `84cb42d3`, `126db75` y el trabajo de la sección de historial.
- `feature/respaldo-restauracion`: rama de trabajo actual, creada desde `f665292`. Último push verificado: `6763d94`. No está integrada a `main`.

## Historial de commits (rama fix/json-malformado-fatal)
- 91019b5: detección de red por redes validadas y bandera de primer plano pendiente.
- 49f8ad8: reproducir desde la cola.
- 39342f2: renombrado del test de pausa manual.
- fbf8642: correcciones de tests de reconexión y D1.
- 8d711d0: tests de shouldBeOngoing.
- 0aefb3c: sub-fase 2.1, recomendaciones por radio RDAMVM con ranking híbrido.
- 6b7ebe6: sub-fase 2.2, recarga por lotes de 10 con cerrojo compartido.
- e3ffd7a: sub-fase 2.3 fase A, persistencia de Autoplay en DataStore.
- 69e3f66: sub-fase 2.3 fase B, etiquetas de origen en reproductor y cola (Descargas, Favoritos, Recomendada).
- 8947b58: sub-fase 2.4a, orden manual de favoritos con migración de base de datos 10→11.
- f596d3a: descargas, la más reciente arriba (`downloadedAt DESC`). Sin arrastre. Prueba en teléfono aprobada.
- 12a1fa9: sub-fase 2.4c, reproducir desde la lista con 5 semillas repartidas para las recomendaciones. Prueba en teléfono conforme.
- f82ede6: sub-fase 3.2a, sugerencias de búsqueda desde YouTube Music combinadas con el historial local. Incluye la corrección 3.2a-fix. Prueba en teléfono aprobada.
- 322b6af: sub-fase 3.2b, desplegable de búsqueda con búsquedas recientes y sugerencias. Prueba en teléfono aprobada.
- 353dafc: sub-fase 3.1, componente `ScreenHeader` compartido por Inicio, Biblioteca y Buscar. Prueba en teléfono aprobada.
- 3a8d9b1: sub-fase 3.3, Biblioteca (contadores en pestañas, Reproducir/Mezclar, cuadrícula de playlists, estados vacíos con acción) y corrección del reordenamiento de playlists. Probada completa en teléfono.
- f549fe1: test de regresión del orden de playlists (`PlaylistReorderTest`).
- 0ad51b6: corrección de portada y orden en la lista de playlists. Prueba en teléfono aprobada.
- f4d0d462: chore, ignorar `.artifacts/` y `test_*.txt` en `.gitignore`.
- 84cb42d3: relanzar `CancellationException` en `YouTubeMusicClient.getSearchSuggestions`, con prueba unitaria.
- 126db75: Fases 1 a 3 de la línea visual (tema Noche/Arena, carátula en el reproductor y compartir canción). Push verificado.
- f665292: colores fuera del tema. Botón de Spotify con `onPrimary` del tema activo y advertencia ámbar por tema. Push verificado.

## Historial de commits (rama feature/respaldo-restauracion)
- 68e7cbf: login web de Spotify (WebView, sesión `sp_dc`, parser de embeds y enlaces públicos). Push hecho, pero el commit no compilaba desde cero (faltaban XML y `DataStoreSpotifyTokenStore.kt`).
- 4c91a9c: corrección de compilación y del interceptor de Spotify. El interceptor leía el token de Room mientras el repositorio lo guardaba en DataStore, así que las llamadas a `api.spotify.com` salían sin autorización. Push verificado.
- 0022730: respaldo completo. Exportar e importar JSON con fusión por id, reglas de Auto Backup con exclusiones explícitas, migración de base a versión 12 (elimina `spotify_token`), reconciliación de descargas al arrancar, preferencia de red persistida (`download_network`) y pantalla de Respaldo. Push verificado.
- 6763d94: Ajustes. Sección Respaldo y fila "Solo por Wi‑Fi" en Descargas, conectadas a la pantalla de Respaldo y a `DownloadNetworkSettings`. Push verificado.

## Decisiones aprobadas
- Reanudar una vez al volver la red, aunque se agoten los 4 intentos.
- Sin red validada: cero intentos, cero timers y cero llamadas de red.
- 4 intentos por caída: 5 s, 10 s, 20 s, 30 s. Luego espera el siguiente evento de red.
- Red disponible = al menos una red validada (Wi-Fi, datos o Ethernet). Sin VPN.
- Prioridad de red: Wi-Fi > Ethernet > datos > activa.
- Primer plano: con canción cargada, el servicio queda en primer plano. Se suelta al cerrar sesión o si el usuario descarta la notificación.
- Recomendaciones: radio de YouTube Music (RDAMVM) como fuente, con cascada GET_RELATED de respaldo.
- Ranking: 0.70 historial + 0.30 posición de la radio. Diversidad: no repetir artista seguido si hay alternativas.
- Lote de 10; recarga al quedar 3 o menos en la cola. Si el lote queda incompleto, hasta 2 llamadas extra.
- Autoplay: persistido en DataStore (`isAutoplayEnabled`), botón en reproductor y switch en Ajustes sincronizados.
- Etiquetas de origen: una sola etiqueta con prioridad Descargas > Favoritos > Recomendada. "Recomendada" no persiste tras reinicio.
- Orden de favoritos: manual, persistido en `songs.favoritePosition`. Favorito nuevo arriba. Base en versión 11.
- Orden de descargas: sin arrastre. Se muestran por `downloadedAt DESC`.
- Orden de playlists: toda lectura que alimenta la UI debe respetar `position`. `@Relation` no garantiza ese orden.
- Reproducir desde una lista (2.4c): tocar una canción reproduce el resto en orden. Al agotarse la cola, las recomendaciones se siembran con hasta 5 canciones repartidas: índices `distinct(sorted([0, n/4, n/2, 3n/4, n-1]))`.
- Reproducir una canción suelta: su semilla es la propia canción.
- Restauración tras reinicio del servicio o reconexión Bluetooth: usa como semilla la canción actual. Limitación conocida; persistir la lista original requiere tocar `XploitMediaService` (zona sensible).
- Sugerencias de búsqueda: historial local (máximo 3) más YouTube Music (máximo 5), con `music/get_search_suggestions` del cliente WEB_REMIX, sin inicio de sesión. El endpoint no es oficial.
- Piped (`/suggestions`) sigue comentado en `HomeViewModel`. Zona sensible; no se reactiva sin revisión.
- Desplegable de búsqueda: se abre al enfocar el campo, se cierra al perder el foco o al buscar. Sin texto muestra búsquedas recientes; escribiendo muestra sugerencias.
- Dirección visual: propuesta 2 (oscura, azul acero). Paleta actual de `Color.kt`.
- Advertencia ámbar: `NocheWarning` (#FFC107) y `ArenaWarning` (#A06A00), expuestos como `ColorScheme.warning`.
- `LyricsView.kt` se queda en HEAD. Cambiar el color del degradado de desvanecimiento hizo que las letras no aparecieran; la causa exacta no está confirmada.
- Cabecera común (3.1): componente `ScreenHeader` para Inicio, Biblioteca y Buscar.
- Biblioteca (3.3): contadores en pestañas (Recientes con tope de 20), playlists en cuadrícula de 2 columnas, Reproducir y Mezclar, estados vacíos con botón a Buscar.
- Recientes: el botón Limpiar no se implementa (decisión de Paolo). Recientes se alimenta de `songs.lastPlayedAt`.
- Rama `spike/sugerencias-ytm`: se conserva como referencia y no se mezcla.
- Tema visual: Noche por defecto y Arena, en Ajustes > Interfaz. Clave `theme_mode` en `xploit_settings`.
- Reproductor: carátula de 240 dp con esquinas de 24 dp en lugar del disco, anillo de progreso, placeholder con nota musical.
- Compartir canción: tarjeta 1080×1920 con portada, título, artista, una línea de letra y el enlace. Sin QR y sin botón. Acceso: ícono junto al "me gusta", menú y listas.
- Ajuste de compartir: "Solo portada" (por defecto) o "Con audio". Clave `share_mode`. "Con audio" queda como TODO y no envía audio.
- Compartir con audio: no se extrae audio de streams de YouTube para armar clips, porque redistribuye música con derechos de autor. Esta función no se sube al repositorio y queda a cargo de Paolo en su copia local.
- Línea de letra en la tarjeta: solo la línea que suena en ese momento, nunca estrofas.

### Respaldo y restauración (rama feature/respaldo-restauracion)
- Alcance del respaldo: base Room (`xploit_music.db`, con `-wal` y `-shm`) y DataStore `xploit_settings`.
- Excluidos del respaldo: audio descargado (`downloads/`), cachés, sesión web de Spotify (`spotify_web_session.xml`), sesión OAuth (`spotify_oauth_session.xml`), `app_webview/` y tokens. Los tokens viven en `noBackupFilesDir`, que Android excluye por diseño.
- Tokens de Spotify: al restaurar se borran. El usuario vuelve a iniciar sesión en Spotify.
- Auto Backup y JSON usan exclusiones explícitas en `data_extraction_rules.xml` y `backup_rules.xml`, y `allowBackup="true"` en el manifiesto.
- Exportar e importar JSON desde la pantalla Respaldo (Ajustes > Respaldo). Esquema `schemaVersion = 1`.
- Importar copia FUSIONA por id (decisión de Paolo, reemplaza la decisión anterior de reemplazo). Canciones, favoritos, playlists, recientes e historial se fusionan sin duplicar. Una playlist con el mismo id reemplaza sus canciones por las del archivo, con su orden.
- Importar muestra un diálogo con los conteos antes de escribir.
- Descargas al importar: si el audio ya está en el teléfono, queda `COMPLETED`; si no, queda `PENDING` y se descarga sola según la preferencia de red.
- Auto Backup también deja las descargas pendientes como `PENDING` (unificado con el import).
- Preferencia de red (`download_network`, en `xploit_settings`): "Solo por Wi‑Fi" por defecto. Se traduce a `NetworkType.UNMETERED`; la opción móvil usa `CONNECTED`. `UNMETERED` incluye Ethernet, aceptado.
- El switch "Solo por Wi‑Fi" aparece en Descargas y en Ajustes, leyendo la misma preferencia.
- Migración de base a versión 12: elimina la tabla `spotify_token`. Los tokens existentes se pierden y el usuario vuelve a iniciar sesión una vez.

## Pendientes
- Integrar `feature/respaldo-restauracion` a `main`. Pospuesto por decisión de Paolo. Antes hay que revisar qué commits tiene `main` que la rama no tiene, y si hay conflictos.
- Comprobación de la copia automática de Google (Auto Backup) con `adb shell bmgr backupnow` y reinstalación con la misma firma. No verificada. La exportación manual sí quedó probada en teléfono.
- Riesgo de Spotify (sesión web con cookie `sp_dc` y tokens de endpoints internos): no está permitido por los términos de Spotify. Aceptable para uso personal y de estudio. Revisar antes de cualquier publicación.
- Regla 11 de `AGENTS.md` (trailer de coautoría con el modelo real): Paolo decidió usar `Claude Haiku 5.5` en los commits de esta sesión. La regla queda por revisar.
- Tarjeta completa de notificación en pausa por red. Diagnóstico pendiente con `dumpsys media_session`. El intento anterior está en stash (`forwarding-player-pausa-red`) y no debe aplicarse sin diagnóstico.
- Persistir la lista original de reproducción para la restauración tras reinicio (requiere revisar `XploitMediaService`).
- Stash `fuera-de-alcance-net-lyrics`: red, DNS, lyrics. Revisar aparte.
- Stash `fase5-fallida`: pendiente de revisar, no aplicar.
- Medición de batería con Energy Profiler (D4).
- Verificar hosts Piped/Invidious.
- Fila de Ajustes y cambios de audio/clip: sin commitear, en la copia local de Paolo. Se revisan antes de cualquier commit.
- Decidir la política de trailer para commits hechos con OpenCode/DeepSeek (regla 11).
- Revisar el mensaje de los commits `0ad51b6` y `3a8d9b1`: caracteres mal codificados en la consola de Windows. Verificar que git guarda UTF-8 correcto.
- Archivos fuera de commits: `AGENTS.md` y `docs/`. No deben entrar en commits del proyecto.

## Cambios locales sin subir
- Trabajo de la sub-fase de audio para compartir, a cargo de Paolo. No se sube al repositorio.
- Archivos modificados: `DataStoreShareSettings.kt`, `ShareSettings.kt`, `PlayerScreen.kt`, `SettingsViewModel.kt`, `ShareHelper.kt`, `file_paths.xml`, `InMemoryShareSettings.kt` (test), y en `SettingsScreen.kt` el bloque de clip de audio.
- Archivos nuevos: `ShareAudioResolver.kt`, `ShareClipPlanner.kt`, `StoryClipExporter.kt`, `YuvFrameData.kt`, y las pruebas de clip.
- Antes de cualquier push, revisar que ninguno de estos archivos esté en el commit.

## Documentación del proyecto
- `AGENTS.md`: creado por un agente DeepSeek V4.1 Flash Free, por encargo de Paolo. Contiene las 12 reglas operativas para agentes. Sin rastrear.
- `docs/`: copia local de este estado. Sin rastrear.

## Estado actual
- Rama de trabajo: `feature/respaldo-restauracion`. Último push verificado: `6763d94`. Árbol con cambios locales de audio y la fila de Ajustes sin commitear.
- Tests en `6763d94` (worktree limpio): 375 pasadas, 0 fallos, 3 omitidas, 378 total. `assembleDebug` correcto.
- Tests en la copia de trabajo de Paolo (incluye pruebas de audio sin subir): 399 pasadas, 0 fallos, 3 omitidas, 402 total.
- Modelos: 2.4c, 3.2a, 3.2a-fix y 3.2b con Sonnet 4.6 (Thinking); 3.1, 3.3, reordenamiento, portada, test de regresión, `.gitignore`, `CancellationException`, Fases 1 a 3, login web, respaldo y Ajustes con gemini-3.6-flash (y DeepSeek V4.1 Flash Free en la corrección del interceptor).
- Quién tiene el turno: Paolo.
- Próximo paso: decidir cuándo integrar `feature/respaldo-restauracion` a `main`. Después, diagnosticar la notificación en pausa por red y, si se aprueba, persistir la lista original de reproducción.
