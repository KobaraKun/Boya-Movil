# Boya Móvil

App de Android que manda los avisos del móvil a la isla de **Boya** (en tu PC), por tu Wi-Fi y cifrados (AES-256-GCM). No usa internet ni ningún servidor intermedio.

> Aviso honesto: este proyecto está escrito pero **no se ha podido compilar ni probar en un móvil** donde se creó. El protocolo y el cifrado sí están probados contra el receptor de Boya (con un cliente Java equivalente). Si la compilación de GitHub da algún error la primera vez, pásaselo a Claude tal cual.

**Versión 1.29.1** (con Boya 0.48.2 en el PC): los widgets se ponen al día solos al cambiar de canción, de portada o al pausar (con el móvil encendido y desbloqueado o en la pantalla de bloqueo), y al suspenderse o volver el PC. Ya no se quedan con la portada de otra canción. El de Música estrecho y alto enseña la portada entera, con los botones y el volumen debajo.

**Versión 1.29.0**: los widgets cambian de forma según el tamaño que les des. Se pueden dejar en una **fila** o en un cuadro **pequeño**, y al estirarlos salen más datos (Equipo: GHz, memoria total, internet y respuesta) o la portada grande con botones de **volumen** (Música). Además, el procesador ya no sale con una raya, y se ponen al día al desbloquear el móvil (con el envío de avisos activado).

**Versión 1.28.2**: al duplicar la pantalla del PC, la pastillita de los botones ya no tapa la isla del PC: se pone de pie en la franja negra del lado, debajo del punto rojo. **Salir** cierra todo de una vez. Y si solo estás viendo el PC, en lugar del botón gris «Cerrar» está la misma pastillita con **Controlar** (el PC vuelve a pedir permiso) y **Salir**.

**Versión 1.28.1**: al controlar el PC, deslizar el dedo por la barra de título de arriba mueve la ventana, no solo desde la pastillita. Con Boya 0.48 en el PC, **Inicio** se abre en el móvil cuando es la segunda pantalla.

**Versión 1.28.0**: al controlar el PC, los botones ya no están en una barra a la derecha. Hay una pastillita arriba, en el centro: un toque la abre en una fila, y se cierra sola al usarla o al tocar fuera. Si arrastras desde ella, mueves la ventana de debajo. Botones nuevos: **Todo**, **Inicio**, **Ventanas**, **Escritorio** y, si hay más de una pantalla, **Otra pantalla** (manda la ventana a la otra).

**Versión 1.27.1**: al ampliar ya no sale el aviso «Alguien está usando el PC» cada vez que mueves el ratón del PC, y el punto de estado va en la franja negra de la cámara, sin tapar las ventanas.

**Versión 1.27.0** (necesita Boya 0.46 en el PC): en «Ver el PC» se elige entre **Duplicar** (lo de siempre) y **Ampliar**: el móvil es una segunda pantalla del PC, con su forma, a la izquierda o a la derecha y con la letra al tamaño que quieras. Hay que instalar antes un monitor virtual en el PC, una sola vez; si falta, la app lo dice. Incluye una guía por si el PC se queda en negro.

**Versión 1.26.0** (necesita Boya 0.45 en el PC): en «Ajustes del PC», junto al volumen, se ve **por dónde suena el PC** (altavoces, barra de sonido, auriculares…) y al tocarlo se elige otra salida.

**Versión 1.25.2**: en «Ajustes del PC», el botón de reproducir y pausar ya no vuelve un momento atrás al pulsarlo, y al cambiar de canción el título y la portada salen antes.

**Versión 1.25.1** (con Boya 0.44.3 en el PC): en «Equipo en vivo» ya no desaparecen datos al entrar, la velocidad de internet baja a kb/s cuando es pequeña y el nombre de la gráfica cabe en una línea. La portada y «Qué apps se envían» cuentan las mismas apps.

**Versión 1.25.0** (con Boya 0.44.2 en el PC salen también los GHz): **Equipo en vivo**, **Ajustes del PC** (antes «Control remoto») y **Qué apps se envían** estrenan el aspecto de la portada. En Ajustes del PC se ve la portada de lo que suena, cada grupo dice cómo está sin abrirlo y el volumen se silencia tocando su icono. Las apps tienen pantalla propia, con su icono real y un filtro. En «Ver el PC»: botón **Cancelar** mientras esperas, el zoom encaja solo al volver casi al tamaño entero, y los botones se quedan casi transparentes a los 4 segundos (el primer toque los enseña; el rojo no cambia).

**Versión 1.24.1**: el botón para usar otro PC ya no sale cortado, la lista de apps se ordena bien con tildes, y en «Equipo en vivo» el procesador sale casi al momento.

**Versión 1.24.0**: pantalla nueva **«Pantalla y control»** con los ajustes a medida: velocidad al desplazar, inercia y pulsación larga al controlar el PC; cuándo se corta y cuánto dura la pausa cuando el PC controla el móvil; y lado, tamaño y segundos del aviso lateral. «Ver el PC» y «Enseñar mi móvil» estrenan el aspecto de la portada, con 30, 60 y 120 FPS de un toque o a medida. «Ver el PC» se prepara en vertical y gira solo al empezar.

**Versión 1.23.2**: la ayuda de los avisos sin texto dice el nombre exacto de la opción en los Samsung, «Desactivar protecciones de uso compartido de pantalla».

**Versión 1.23.1**: al controlar el móvil desde el PC, la rueda del ratón ya no lo deja en pausa, y el teclado del móvil se esconde mientras escribes desde el PC (vuelve en cuanto tocas tú la pantalla o se acaba el control). En «Enseñar mi móvil al PC» hay un botón que lleva a la opción de Android que tapa el texto de los avisos al compartir (Android 15 o posterior).

**Versión 1.23.0** (necesita Boya 0.43 en el PC): **controlar el móvil desde el PC**. Está apagado de serie: se enciende en «Enseñar mi móvil al PC» → «Dejar que el PC controle este móvil», y Android obliga a activar a mano el permiso de accesibilidad. Cada vez pregunta y pide la huella o el PIN. Mientras dura hay un aviso que se recoge en un lateral como una pestaña roja: al tocarla sale «Cortar», y se puede arrastrar. Si tocas la pantalla, el PC queda en pausa; al bloquear el móvil se corta. El PC no puede tocar los Ajustes, las instalaciones, las tiendas de apps, los pagos de Google y Samsung ni Boya Móvil, ni escribir contraseñas. Con ese permiso Boya Móvil solo mira qué app está delante. Si la app de tu banco no se abre, marca «Quitar el permiso al terminar cada vez». Con la Protección avanzada de Android 17 no funciona.

**Versión 1.22.1**: al controlar el PC, el **S Pen funciona como el dedo**: deslizar mueve la página (antes seleccionaba), mantener es clic derecho y mantener y arrastrar selecciona. Con el botón del lápiz pulsado, arrastrar selecciona sin esperar.

**Versión 1.22.0**: controlar el PC, más cómodo. **S Pen**: mantenerlo quieto es clic derecho, y solo arrastra si lo mueves enseguida. **Deslizar**: la página sigue sola al soltar (inercia), se cuenta el gesto entero y un toque la frena. **Clic derecho con el dedo**: perdona un pequeño temblor.

**Versión 1.21.2**: en el widget «Música · portada grande», los títulos largos ocupan hasta dos líneas.

**Versión 1.21.1**: widgets ajustados al tamaño real: portadas más grandes (y más nítidas con Boya 0.41.1), textos algo mayores y menos huecos.

**Versión 1.21.0**: **widgets nuevos**, dos de cada: «Equipo · anillos» y «Equipo · barras», «Música · portada grande» y «Música · botones grandes». La portada necesita Boya 0.41 en el PC. Con el PC apagado dicen cuándo se vio por última vez y tienen «Reintentar». Los datos se actualizan al tocarlos o cada media hora, más o menos.

**Versión 1.20.1**: los cuatro cuadros de la pantalla principal quedan igual de altos, sin textos partidos, y las letras y filas menos separadas.

**Versión 1.20.0**: **aspecto nuevo** de la pantalla principal y el mismo icono que Boya en el PC (con versión de un solo color para los iconos con tema de Android 13+). Las funciones son cuatro cuadros, los ajustes van en una sola lista y, si no hay conexión, hay un botón «Reintentar»; además lo comprueba sola al abrir la app. Al bajar, el contenido ya no se mezcla con la hora.

**Versión 1.19.0** (necesita Boya 0.40 en el PC, con el control encendido en sus Ajustes): **controlar el PC** mientras ves su pantalla. Marca «Controlar también el ratón y el teclado», confirma con la huella o el PIN y acéptalo en el PC. Tocar es clic, mantener es clic derecho, mantener y arrastrar selecciona, deslizar es la rueda y dos dedos amplían. El S Pen mueve el ratón al acercarlo. El teclado lleva encima Esc, Tab, Ctrl, Alt, Mayús, Win, Supr y flechas. Si alguien usa el PC, el móvil queda en pausa; al salir de la app se corta.

**Versión 1.18.0** (necesita Boya 0.39 en el PC): **enseñar la pantalla del móvil en el PC**. Desde «Enseñar mi móvil al PC» o tocando el aviso cuando el PC lo pide: eliges calidad (720, 1080 o 1440) y FPS, Android pide permiso cada vez y un aviso fijo deja parar cuando quieras. Las apps protegidas salen en negro.
**Versión 1.17.0** (necesita Boya 0.37 en el PC; con una anterior funciona como antes): la **pantalla del PC se ve más fluida**. Conexión continua en vez de una petición por imagen, cada imagen se pinta a su hora aunque el Wi-Fi las traiga a golpes, y el móvil sube su frecuencia de pantalla si hace falta. En Boya sale el nombre del móvil en vez del modelo.
**Versión 1.16.0** (necesita Boya 0.34 en el PC): al ver la pantalla del PC hay un deslizador de **Fluidez de 10 a 120 FPS**.
**Versión 1.15.0** (necesita Boya 0.33 en el PC): **Ver la pantalla del PC** (solo ver): eliges pantalla y calidad, aceptas en el PC y se ve en el móvil en horizontal. Para dejar de ver, «Cerrar».
**Versión 1.14.0** (necesita Boya 0.32 en el PC): en «Control remoto» hay **Energía del PC**: Bloquear, Suspender y Apagar en 1 min / 15 / 30 / 60 / 120 min, con aviso de apagado programado y botón para cancelarlo. Arreglos: el escaneo de la red para encontrar el PC no funcionaba y una segunda descarga/envío ya no corta la primera.
**Versión 1.13.0** (necesita Boya 0.31 en el PC): «Equipo en vivo» muestra también la velocidad de internet del PC (bajada, subida) y la latencia.
**Versión 1.12.0** (necesita Boya 0.30 en el PC): **enviar archivos al PC**. Compartir → «Boya (enviar al PC)» con fotos, vídeos o archivos (uno o varios, hasta 5 GB cada uno); se guardan en Descargas\\Boya del PC, con progreso, cancelar y reanudación si se corta el Wi-Fi.
**Versión 1.11.1**: en «Equipo en vivo» la temperatura se mostraba con «%»; ahora «°C», y los datos de cada gráfica (nombre, memoria, temperatura) van en líneas separadas.
**Versión 1.11.0** (necesita Boya 0.29 en el PC): **Equipo en vivo**: pantalla nueva (botón en la principal) con procesador, memoria, batería, temperatura y cada gráfica (integrada y dedicada) moviéndose cada 3 segundos. Solo mide mientras la tienes abierta.
**Versión 1.10.2**: los avisos del PC tienen icono propio en la barra de estado (encendido, batería, termómetro y monitor con tick) en vez del triángulo de aviso.
**Versión 1.10.1**: arreglo del widget «Equipo»: el texto de abajo («Cargando», la temperatura) se cortaba; ahora cabe entero.
**Versión 1.10.0** (necesita Boya 0.26 en el PC): **recibir archivos del PC** (hasta 5 GB). Boya te avisa, pulsas «Descargar» y se guarda en Descargas/Boya, con progreso, velocidad y cancelar; si se corta el Wi-Fi reintenta desde donde iba.
**Versión 1.9.0**: **varios PC**. Escanea el QR de otro Boya y se suma a los que ya tienes (hasta 5). Los avisos van a todos los PC que tengan el envío activado; el control remoto y los widgets usan el PC «activo» (Vinculación → «Usar … para control remoto y widgets»). Cada PC puede mandar sus órdenes al móvil. Lo que compartes desde otra app va solo al PC activo. Si ya tenías un PC vinculado, se conserva.
**Versión 1.8.0** (necesita Boya 0.25 en el PC): **dos widgets** para la pantalla de inicio. «Boya · PC» (batería del PC, qué suena y anterior / pausa / siguiente) y «Boya · Equipo» (procesador, memoria, batería y gráfica con su temperatura). Se actualizan al tocarlos y como mucho cada 30 minutos (límite de Android). Mantén pulsada la pantalla de inicio → Widgets → Boya Móvil.
**Versión 1.7.0** (necesita Boya 0.24 en el PC): **portapapeles compartido** (lo que copias en el PC llega en silencio al portapapeles del móvil si lo activas en Boya), aviso de **PC suspendido o apagado**, y **copia de seguridad de los ajustes de Boya** (Control remoto → Copia de seguridad: guarda y restaura un archivo, sin claves ni atajos). Del móvil al PC el portapapeles sigue siendo manual (compartir → Boya), porque Android no deja leer el portapapeles en segundo plano.
**Versión 1.6.1** (necesita Boya 0.18.1 en el PC): los avisos que se mandan a la isla llevan el **icono de la app** de origen (48×48, cifrado con el resto).
**Versión 1.6.0** (necesita Boya 0.18 o superior en el PC): **avisos del PC en el móvil**: batería del PC baja, temperatura alta y descarga terminada (se activan en Boya → Ajustes → Boya Móvil, o desde «Control remoto»). Llegan por el canal «Avisos del PC» y solo si has permitido las órdenes de Boya.
**Versión 1.5.0** (necesita Boya 0.16 o superior en el PC): en «Control remoto» hay una sección nueva, **«Controlar el PC»**: pausa/siguiente/anterior, volumen y silencio, brillo, abrir o cerrar la isla, saltar a una pestaña y abrir las apps que tengas fijadas en Boya. Muestra lo que suena y el volumen del PC y se actualiza solo. Es una lista cerrada de acciones: el móvil nunca manda rutas ni órdenes libres.
**Versión 1.4.0** (necesita Boya 0.15 o superior en el PC): **Control remoto**. Un botón nuevo en la pantalla principal abre los ajustes de Boya (aspecto, posición, comportamiento, pestañas, isla compacta, avisos, dock, idioma…) y los cambia al momento en el PC, por el mismo enlace cifrado. La pantalla se monta con lo que manda el PC, así que los ajustes nuevos de Boya aparecen solos. Atajos, repositorios de actualización, rutas de apps y clave del enlace no se pueden cambiar desde el móvil.
**Versión 1.3.0**: pantalla rediseñada. Cabecera en forma de isla, tarjeta de estado con el color de la conexión, secciones desplegables (así no hay una lista enorme), permisos con «Listo / Falta» y lista de apps con inicial. Sigue el modo claro u oscuro del móvil. Sin cambios en el protocolo.
**Versión 1.2.0**: si el PC cambia de dirección (otro Wi-Fi, o conectado a la zona Wi-Fi de este móvil), la app lo busca sola en las redes en las que está el móvil y se reconecta. Solo lo acepta si responde cifrado con tu clave de enlace. Para la zona Wi-Fi, en el PC hay que permitir a Boya en el cortafuegos de Windows para redes públicas (Boya 0.12: Ajustes → Móvil → «Permitir en cualquier red»).
**Versión 1.1.0** (necesita Boya 0.8 o superior en el PC): batería del móvil en la isla, «hacer sonar el móvil», descartar y responder avisos desde la isla, y enviar textos o enlaces en los dos sentidos.
**Versión 1.0.1:** añade la compilación automática en GitHub y la firma con tu clave.

## Compilar y publicar con GitHub (sin Android Studio)
GitHub compila la app por ti y publica el APK. Solo se hace una vez; después, cada cambio se compila solo.

1. **Repositorio.** En GitHub crea un repositorio **público** (por ejemplo `boya-movil`). Tiene que ser público para que el QR de descarga y el actualizador puedan bajar el APK.
2. **Subir el proyecto.** En el repositorio: *Add file → Upload files*, arrastra **el contenido** de esta carpeta (no la carpeta en sí) y pulsa *Commit*. Asegúrate de que se sube la carpeta oculta `.github` (si el navegador no la deja, arrastra la carpeta `.github` por separado o usa GitHub Desktop).
3. **Firma (recomendado).** En *Settings → Secrets and variables → Actions → New repository secret* crea los 4 secrets del archivo `FIRMA-BoyaMovil-PRIVADO.txt` que te pasó Claude: `BOYA_KEYSTORE_B64`, `BOYA_KEYSTORE_PASS`, `BOYA_KEY_ALIAS`, `BOYA_KEY_PASS`. Sin ellos compila igualmente, pero con una firma temporal y la app no se podrá actualizar encima más adelante. Guarda ese archivo en un sitio seguro y **no lo subas al repositorio**.
4. **Compilar.** Pestaña **Actions** → «Compilar Boya Móvil» → *Run workflow* (también se ejecuta solo cada vez que subes cambios). Tarda unos 5 minutos. Si sale en verde, en *Releases* aparece `Boya Móvil 1.0.1` con **BoyaMovil.apk**.
5. Si sale en rojo, abre la ejecución, copia el error y pásaselo a Claude.

Cada versión nueva debe subir `versionCode` (y `versionName`) en `app/build.gradle.kts`; la etiqueta de la release es `v<versionCode>`.

## Instalar
- En Boya → Ajustes → Boya Móvil escribe tu repositorio (`usuario/boya-movil`) y pulsa **QR para descargar Boya Móvil**. Escanéalo con la cámara del móvil y se baja el APK. Android pedirá permitir instalar desde el navegador.
- También vale copiar el APK al móvil y abrirlo.

## Vincular con Boya
1. En el PC, con Boya abierto: pestaña **Móvil → Vincular… → Vincular móvil**. Sale un QR.
2. En el móvil: abre Boya Móvil → **Escanear QR de Boya** (o con la cámara normal: se abrirá la app con el código y pulsas «Vincular»). Si no puedes escanear, **Copiar código** en Boya y pégalo en la app.
3. Móvil y PC deben estar en la **misma red Wi-Fi**. La primera vez Windows puede preguntar por el cortafuegos: acepta en **Redes privadas**.
4. En la app: **Abrir acceso a notificaciones** y activa Boya Móvil. En Android 13+ con apps de fuera de Google Play puede hacer falta antes: Ajustes → Aplicaciones → Boya Móvil → ⋮ → **Permitir ajustes restringidos**.
5. Pon la app en **Sin restricciones** de batería (botón en la app); si no, el móvil la duerme y dejan de llegar avisos.
6. Prueba con **Enviar aviso de prueba**.

## Actualizar
- En la propia app, sección **Actualizaciones**, escribe el repositorio, **Buscar actualización** y **Descargar e instalar**. Solo descarga desde `github.com/<tu repositorio>/releases/download/…`.

## Funciones con el PC (versión 1.1)
- **Batería**: Boya muestra el porcentaje y si está cargando en la pestaña Móvil.
- **Hacer sonar**: desde Boya, el móvil suena como una alarma a todo volumen hasta que lo pares (en la notificación, en la app o desde Boya). Se para solo a los 60 s.
- **Avisos**: en la pestaña Móvil de Boya salen los últimos avisos con ✕ (descartarlo en el móvil) y ↩ (responder, si la app lo permite: WhatsApp, Telegram, SMS…). La respuesta sale desde la propia app, así que no hace falta desbloquear el móvil.
- **Texto móvil → PC**: en cualquier app, Compartir → «Boya (enviar al PC)». Llega copiado al portapapeles del PC.
- **Texto PC → móvil**: escríbelo en Boya (pestaña Móvil). Se copia al portapapeles y sale como aviso; si es un enlace, al tocarlo se abre.
- Se puede apagar todo esto con «Permitir órdenes de Boya» en la app.
- Limitación: las órdenes del PC llegan con una conexión que la app mantiene abierta. Si el móvil está en reposo profundo o Android duerme la app, pueden tardar o no llegar (por eso conviene «Sin restricciones» de batería).

## Qué se envía y qué no
- Se envía: título y texto de cada aviso, nombre de la app. Filtro por apps en la pantalla «Qué apps se envían».
- No se envía: avisos marcados como privados, de música/progreso/servicios, avisos fijos (se pueden activar), resúmenes de grupo ni avisos repetidos idénticos.
- Si el PC no responde, se reintenta durante 4 minutos y luego se descarta.

## Seguridad
- Todo va cifrado con una clave de 32 bytes que solo existe en el QR de vincular. Sin la clave, el PC rechaza cualquier petición. Cada aviso lleva fecha e identificador únicos (no se pueden repetir).
- La app solo acepta vincular con direcciones de red local (192.168.x.x, 10.x.x.x, 172.16–31.x.x).
- El QR de vincular contiene la clave: no lo enseñes ni lo compartas. Boya lo oculta solo a los 2 minutos o al vincular. «Desvincular» en Boya cambia la clave.
- La app no tiene copia de seguridad de Android (`allowBackup=false`), así que la clave no sale del móvil.
- Si cambia la IP de tu PC (el router se la reasigna), vuelve a escanear el QR. Para evitarlo, reserva una IP fija para el PC en tu router.
