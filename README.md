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
| OK / Menú | Elegir cada cuánto cambia (1 min a 1 hora) y actualizar la lista |
| Atrás | Salir |

## Agregar o quitar cámaras

Edita `lista/camaras.json` directamente en GitHub. La app descarga la lista al abrirse
(o con OK → *Actualizar lista*), así que **no hace falta reinstalar**.

Cada cámara usa una de estas fuentes:

```json
{ "nombre": "Lugar", "region": "Región", "youtube": "https://www.youtube.com/watch?v=XXXXXXXXXXX" }
{ "nombre": "Lugar", "region": "Región", "youtube": ["ID1", "ID2"] }
{ "nombre": "Lugar", "region": "Región", "youtube_canal": "UCxxxxxxxxxxxxxxxxxxxxxx" }
{ "nombre": "Lugar", "region": "Región", "web": "https://pagina-con-video.cl/..." }
```

- `youtube`: un video en vivo (ID o enlace). Si pones varios, prueba en orden hasta que uno funcione.
- `youtube_canal`: muestra lo que ese canal esté transmitiendo en vivo (útil cuando el canal reinicia la transmisión y cambia el ID).
- `web`: una página con reproductor; la app deja solo el video a pantalla completa.
- `"desactivada": true` oculta una cámara sin borrarla.

Las cámaras que no cargan en ~35 segundos se saltan solas.
