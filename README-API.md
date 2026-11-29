# Conexión de TinNoMore con la API

La aplicación actual es **0.4.3-api** (código 7). Consulta `LEEME-0.4.3.md` en esta carpeta o en la raíz de la entrega: incluye widget 4×1, botón central de actualización y frecuencia centrada al guardar. El informe `MODELO-Y-PRUEBA-CRISIS-0.4.3.md` revisa el modelo y la prueba de tinnitus/ansiedad por separado. La API ya fue publicada por el equipo; no se requiere modificar el servidor para actualizar la app.

Lo que sigue documenta la integración original 0.4.1. Sus instrucciones de despliegue son históricas y no deben repetirse para esta actualización. La sincronización manual de crisis ahora usa la conexión disponible; la automática mantiene sus restricciones de red y batería. Las demás conexiones descritas se conservan.

## Integración 0.4.1-api, sobre la versión del equipo 0.4.0

Esta entrega parte del ZIP `TinNoMore-0.4.0-HU06-07-17-18-23-24.zip`. No sustituye la carpeta de trabajo anterior. La aplicación está en `TinNoMore-HU02/` y el servidor preparado en `TinNoMore-server-main/`.

Fuentes consultadas el 5 de octubre de 2026:

- [API publicada](https://api.tinnomore.xyz/docs). Se incluye una copia de su contrato en `api-openapi-live.json`.
- [Chat compartido sobre HU-02](https://chatgpt.com/s/cx_6abef98b710c819199b1ce3f24ad2e7b).
- [Chat actualizado de la versión 0.4.0](https://chatgpt.com/s/cx_6ac42044fe14819189d939818968bd18).
- Los dos ZIP entregados. Los documentos anteriores se conservan como antecedentes; esta guía describe el comportamiento de la integración actual.

## Qué conecta la aplicación

| Función existente | Conexión implementada |
|---|---|
| Registro e inicio de sesión | `/api/v1/auth/register`, `/auth/login`, `/users/me`; rol e identidad del servidor |
| Cierre de sesión | Revocación remota y eliminación de la sesión del teléfono |
| Editar perfil y contraseña | `/api/v1/users/me`; verifica la contraseña actual y renueva el token tras cambiarla |
| Panel administrador | Lista paginada de cuentas remotas y restablecimiento de contraseña |
| Vínculos | Administrador crea/finaliza vínculos; paciente puede finalizar el suyo; especialista consulta pacientes autorizados |
| Síntomas | Carga, creación y edición de `/sintomas` |
| Terapias | Historial de `/terapias`, incluyendo sesiones terminadas desde app, widget o notificación |
| Perfiles sonoros | Carga, creación, edición y solicitud de eliminación de `/perfiles-sonido` |
| Audiometría | Carga y creación de `/audiometrias`, con seis umbrales y oído correcto |
| Medicamentos | Carga, creación, edición y solicitud de eliminación de `/tratamientos`; formulario incorpora frecuencia y fecha final |
| Crisis HU-02 | `/crisis/sync`, `/crisis/feedback` y descarga de `/api/v1/pacientes/{userid}/crisis` con la misma cuenta del servidor |

Los registros se guardan primero en Room y la barra superior informa si están pendientes, sincronizados o necesitan revisión. WorkManager sincroniza al cambiar datos, al entrar, mientras la pantalla está activa y periódicamente con conexión. La sincronización de crisis conserva Wi-Fi/red sin medición y batería suficiente. Las listas de la API se descargan por páginas de 100, hasta completarlas.

Los permisos del servidor siguen siendo obligatorios. Los vínculos del especialista se revalidan al actualizar; si la red falla se retira el acceso a las vistas compartidas. La consulta en pantalla se refresca aproximadamente cada minuto; no hay notificaciones instantáneas de revocación desde el servidor.

Las crisis recuperadas en otro teléfono incluyen fecha, intensidad, métricas disponibles, duración e impacto en el sueño. El historial distingue las crisis manuales y las observaciones confirmadas. Descargar no vuelve a generar alertas, entrenar el detector ni enviar los eventos. El paciente recupera su modelo al sincronizar, incluso si ese teléfono todavía no tiene capturas. El especialista vinculado recibe el historial, sin pesos del modelo ni feedback bruto.

## Probar la app

1. Abre `TinNoMore-HU02/` en Android Studio con SDK 36 y el JDK incluido. También puedes compilar con `gradlew.bat :app:assembleDebug :app:testDebugUnitTest`.
2. La URL por defecto es `https://api.tinnomore.xyz/`. Para otra instalación HTTPS: `-PapiBaseUrl=https://tu-servidor/`. La barra final es obligatoria. Usa una instalación separada para otro servidor: la app vincula sus datos al primer servidor autenticado y evita reutilizarlos en otro entorno.
3. Instala el APK de depuración entregado. Para actualizar una instalación existente debe coincidir la firma. Si no coincide, usa otro emulador/dispositivo; no hace falta borrar datos para revisar el proyecto.
4. Regístrate o inicia sesión con una cuenta real de la API. Las cuentas demo locales no autentican contra el servidor. No se incluyen credenciales de administrador.
5. Guarda un síntoma con duración e impactos. Pulsa **Actualizar** y comprueba el estado. Abre la misma cuenta en otro dispositivo para comprobar la descarga.
6. Para probar especialistas, un administrador del servidor debe crear el vínculo. Usa esa cuenta de especialista en el segundo dispositivo.

No se crearon cuentas ni registros de prueba en producción durante esta entrega. Se verificaron públicamente `/health` (200), `/health/ready` (200) y `/api/v1/users/me` sin token (401). Las escrituras se probaron con datos sintéticos en servidores de prueba.

## Datos anteriores y representación

- Migración aditiva de Room 6 a 7; conserva usuarios e historiales. Se mantienen las migraciones anteriores y la base de crisis HU-02. No hay borrado automático de bases.
- Los IDs locales numéricos se relacionan con UUID remotos en una tabla explícita. **No se unen cuentas por coincidencia de correo o RUT**. Los registros de cuentas locales anteriores permanecen en sus cuentas locales y no se suben automáticamente. Esta versión inicia sesión con cuentas del servidor; migrar el historial de una cuenta local requiere un procedimiento explícito de vinculación, no incluido aquí.
- El servidor requiere duración e impactos del síntoma. Los registros incompletos se conservan y se indican como pendientes de corrección; nunca se convierten valores desconocidos en cero.
- Tratamientos requiere dosis y frecuencia. La fecha inicial es la fecha UTC del registro; la fecha final es opcional. No se inventan pautas de medicación para registros antiguos.
- La API guarda minutos y dB enteros de terapia. Se envían minutos completos y dB redondeados; los segundos y el nivel originales se conservan localmente. En otro dispositivo solo puede recuperarse la precisión publicada por el servidor.
- Color, tipo de ruido, intensidad del perfil sonoro y resultado del predictor audiométrico son extensiones locales sin campo equivalente en esta API. El servidor no puede restaurar esas preferencias entre dispositivos. La inferencia por umbrales continúa en el teléfono.
- La política del servidor puede rechazar eliminaciones. En ese caso el registro local permanece y se informa del rechazo. No se ofrece eliminación de cuentas porque no existe esa ruta, ni edición del RUT porque no está aceptada por el contrato.
- La API no publica `/analyze-image`; la app informa que el análisis por imagen no está disponible y permite continuar ingresando umbrales. Se quitaron la clave ficticia y el registro de cuerpos de solicitudes de los clientes antiguos.
- El directorio del especialista solo recibe UUID y nombre; esta API no le entrega RUT ni correo de sus pacientes. La búsqueda disponible usa el nombre, y no se inventan datos de contacto. Las pantallas previas que mostraban esos campos pueden dejarlos vacíos.

## Reintentos y sesión

El token se cifra con Android Keystore, fuera de las copias de seguridad; no se guardan contraseñas remotas. Al vencer la sesión se pide iniciar sesión otra vez, porque el servidor no ofrece un endpoint de renovación. Si se cierra sesión sin red se elimina la credencial local; la revocación remota no puede confirmarse y el token del servidor conserva su vencimiento normal.

La API clínica publicada no admite claves de idempotencia. Antes de un POST se persiste un estado de envío. Si el proceso muere, se pierde la respuesta o un 5xx deja incierto el resultado, **ese POST no se repite automáticamente**. La barra indica que necesita revisión. Esto evita crear registros duplicados en el servidor; requiere que soporte compare el registro local con el servidor y confirme su correspondencia antes de reanudarlo. No se debe borrar el estado de envío para forzar un reintento. La resolución automática de estos casos requiere añadir idempotencia al servidor.

Mientras exista un POST sin confirmación, también se pausa la descarga de ese tipo de registro para esa cuenta: así la posible copia remota no aparece como un segundo registro local. Las descargas de otros tipos continúan. Este bloqueo conservador no aplica a crisis, que sí tiene identificadores idempotentes.

Las ediciones usan PUT al UUID conocido. Las ediciones locales pendientes se conservan durante la descarga. La API no tiene versiones de registro ni ETag: si dos dispositivos editan lo mismo, rige la última escritura aceptada por el servidor.

## Publicar HU-02 en el servidor

**Este cambio está preparado y probado, pero no se desplegó en Oracle Cloud.** La API en línea consultada no anuncia rutas de crisis. Hasta que se publique esta ampliación, la app conserva los eventos locales e informa que el servicio no está disponible.

Usa la carpeta `TinNoMore-server-main/` de esta entrega. Incluye el módulo de crisis del ZIP 0.4.0, sin cambios en sus features, pesos, detector o algoritmo incremental, y un adaptador que valida el JWT central y el UUID del paciente.

El contrato preparado está en `api-openapi-integrated.json`; `api-openapi-live.json` es el contrato publicado que se consultó, anterior a esta ampliación. La nueva lista de crisis admite `limit` de 1 a 100 y `offset`, ordena por fecha descendente y se limita al paciente autorizado. `details` en `/crisis/sync` guarda duración e impacto en el sueño fuera del evento inmutable usado por el modelo, en la misma transacción. El impacto conserva las opciones de 0.4.0: `Ninguno`, `Leve`, `Moderado` y `Alto`.

1. Integra los cambios del servidor con tu repositorio de despliegue, conserva `.env` y las credenciales actuales y realiza la copia de seguridad habitual de los volúmenes.
2. Revisa `requirements.txt`, `Dockerfile` y `compose.yaml`. Se agregan NumPy y scikit-learn 1.8.0, el módulo `crisis/` y el volumen persistente `crisis_data`. PostgreSQL sigue guardando el dominio central; HU-02 usa SQLite persistente en la VM, como la versión entregada por el equipo.
3. Conserva el **nombre de proyecto Compose actual**, además de los volúmenes existentes. Si cambias de carpeta sin conservarlo, Compose puede crear otro PostgreSQL vacío. Sigue el procedimiento de `TinNoMore-server-main/README.md` para reconstruir, migrar y reiniciar con ese mismo proyecto. No uses `down -v`.
4. Comprueba `/health/ready` (revisa PostgreSQL y SQLite) y que `/docs` anuncie `/crisis/sync`, `/crisis/feedback` y `/api/v1/pacientes/{userid}/crisis`. El proxy debe dirigir `/crisis/` y `/api/v1/` al mismo servicio central, sin conservar una ruta antigua a un servicio anónimo separado.
5. Inicia sesión como paciente desde Android, registra una crisis y sincroniza con Wi-Fi. El `patient_id` será su UUID central. El token de otro paciente o de un especialista debe recibir 403.
6. Repite el mismo feedback de prueba: el modelo debe actualizarse una sola vez. Esto sí es idempotente por `event_id`/`feedback_id`.
7. Abre la cuenta en otro teléfono y comprueba el historial con duración e impacto; un especialista con vínculo vigente puede consultarlo y pierde acceso cuando el vínculo finaliza.

No hace falta `CRISIS_TOKEN_SECRET` ni emitir tokens manuales en la API integrada. No se expone `/crisis/session`: una instalación nueva no genera otra identidad paralela. Un modelo previo ligado a un UUID anónimo no se reasigna automáticamente a una cuenta real. El código `backend/` incluido dentro de Android se conserva como antecedente; para este despliegue usa el servidor integrado indicado arriba.

## Validación

Consulta `VALIDACION-API.md` para resultados y comandos. La variante `apiQa` se instala como `com.tinnomore.apiqa`, separada de la aplicación normal, y usa servidores simulados para las pruebas Android de integración. Solo esa variante permite tráfico HTTP local de pruebas; debug/release usan HTTPS.
