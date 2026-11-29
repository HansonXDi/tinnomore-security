> Versión Android actual: 0.4.0. Ver [HU06–HU24](HU06-07-17-18-23-24.md) y [validación v3](VALIDACION-HU-V3.md). Este documento conserva la referencia de HU02.

# TinNoMore — implementación HU-02

Consulta [HU-02.md](HU-02.md) para los siete entregables: features y justificación, comparación de algoritmos, esquemas, contratos, Kotlin y Python. [VALIDACION.md](VALIDACION.md) registra las comprobaciones y límites.

- Android integrado en la navegación existente: formulario rápido, Room, WorkManager, captura opcional de sensores, detector offline y feedback.
- Backend nuevo en `backend/`: FastAPI, SGD incremental por UUID de paciente, SQLite transaccional y sesiones automáticas por perfil.
- UI actualizada: botón destacado de análisis de ruido y pestaña Historial con cada crisis guardada.
- Migración Room 1→2 que conserva datos de la entrega anterior.
- No se modifica ni reentrena el modelo previo de audiometría.
- No se ha desplegado en Oracle Cloud. El backend real no venía en el ZIP: montar el router actualizado, incluida `/crisis/session`. El paciente no configura tokens.

Las pruebas Python se ejecutan desde `backend/` con `python -m pytest -q`. Las Android con `gradle :app:testDebugUnitTest :app:connectedDebugAndroidTest`. Las dependencias ML son numpy y scikit-learn; no se agrega River ni un framework neuronal.

La sesión automática está asociada al perfil local y al dispositivo. Para recuperar una misma cuenta en varios teléfonos hay que integrar el login remoto real; el ZIP original solo contiene login local.
