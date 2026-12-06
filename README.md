# Chile en Vivo 📺🇨🇱

App personal para Android TV que muestra cámaras en vivo de Chile y las va rotando.

## Instalar en el televisor

1. En el TV, instala la app **Downloader** (de AFTVnews) desde Google Play.
2. Permite que Downloader instale apps: *Ajustes → Apps → Seguridad → Fuentes desconocidas* (el nombre cambia según el TV).
3. Abre Downloader y escribe la dirección del APK que aparece en la sección **Releases** de este repositorio
   (`…/releases/download/ultima/ChileEnVivo.apk`).
4. Instala y abre **Chile en Vivo** desde el inicio del TV.

Las versiones nuevas se instalan encima de la anterior con el mismo procedimiento.

## Control remoto

| Botón | Acción |
|---|---|
| ▶ Derecha | Siguiente cámara |
| ◀ Izquierda | Cámara anterior |
| OK / Menú | Ajustes: ver la lista de cámaras y saltar a una, cada cuánto cambia (5, 10, 15, 20, 30 o 60 segundos), calidad del video, música y actualizar la lista |
| Atrás | Salir |

## Agregar o quitar cámaras y radios

Edita `lista/camaras.json` directamente en GitHub. La app descarga la lista al abrirse
(o con OK → *Actualizar lista de cámaras*), así que **no hace falta reinstalar**.

Cada cámara usa una de estas fuentes de YouTube:

```json
{ "nombre": "Lugar", "region": "Región", "youtube": "https://www.youtube.com/watch?v=XXXXXXXXXXX" }
{ "nombre": "Lugar", "region": "Región", "youtube": ["ID1", "ID2"] }
{ "nombre": "Lugar", "region": "Región", "youtube_canal": "UCxxxxxxxxxxxxxxxxxxxxxx", "titulo": "Reñaca" }
{ "nombre": "Lugar", "region": "Región", "youtube_canal": "UCxxxxxxxxxxxxxxxxxxxxxx" }
```

- `youtube`: un video en vivo (ID o enlace). Si pones varios, prueba en orden hasta que uno funcione.
- `youtube_canal` + `titulo`: busca en ese canal la transmisión **en vivo** cuyo título contiene esa palabra.
  Es la forma más estable, porque sigue funcionando aunque el canal reinicie la transmisión y cambie el enlace.
  También acepta el nombre del canal con @ (por ejemplo `"@MarejadasUV"`).
- `youtube_canal` solo: muestra lo que ese canal tenga en vivo.
- `web`: una página con reproductor de video (por ejemplo IPCamLive); la app deja solo el video a pantalla completa.
- Si YouTube bloquea el reproductor incrustado ("el dueño no permite…"), la app abre la página de YouTube como plan B (en la mejor calidad disponible).
- `"desactivada": true` oculta una cámara sin borrarla.

Las cámaras que no cargan en ~35 segundos se saltan solas y la app muestra arriba el motivo.

La sección `radios` es la lista que aparece en *Música*: cada una lleva `nombre` y `url` (transmisión directa MP3, AAC o HLS).
Con una radio encendida, las cámaras quedan en silencio.

## Actualizar la app

En la app: **OK → Buscar actualización de la app**. Si hay una versión nueva, la descarga y abre el instalador.
La primera vez Android pide permitir que *Chile en Vivo* instale apps (se hace una sola vez).
Al abrir la app también se revisa sola y avisa arriba a la derecha si hay una versión nueva.
