<div align="center">

# Morphe Shein

**Patches for SHEIN, applied with [Morphe](https://morphe.software/)**

Shop without popups interrupting you, with automatic coupons and daily rewards.

[![Latest release](https://img.shields.io/github/v/release/OneMoreKyra/Morphe_Shein?label=release)](https://github.com/OneMoreKyra/Morphe_Shein/releases)
[![Downloads](https://img.shields.io/github/downloads/OneMoreKyra/Morphe_Shein/total?label=downloads)](https://github.com/OneMoreKyra/Morphe_Shein/releases)
[![License: GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-blue)](LICENSE)

[English](#english) · [Español](#español)

</div>

---

## English

### Patches

**App:** SHEIN `com.zzkko` · **Supported version:** 15.0.1

<table>
<tr>
<td width="50%" valign="top">

🚫 **Disable promo popups**

Promotional popups no longer interrupt your shopping: gift and credit offers, prize wheels, club and saver invitations, timed campaigns and the offer sheets that pop up over your cart and checkout are closed for you, wherever they appear. Login, payment and other dialogs you actually need are left alone.

Some popups still show up because of how SHEIN handles them; I am actively working on them.

</td>
<td width="50%" valign="top">

🎟️ **Automatic coupons**

When you open checkout, the available codes are tried for you right there in the checkout, each one shown live with its result, and the one that saves you the most is kept. You can also add your own codes.

</td>
</tr>
<tr>
<td width="50%" valign="top">

🎁 **Daily rewards**

Claim the daily check-in, points and game rewards automatically while you are on the rewards screen.

</td>
<td width="50%" valign="top">

🙈 **Hide reward and widget popups**

Skip the "you earned points" and "add our widget" popups, plus the floating offers that follow you around the app.

Same as the previous one: SHEIN actively adds new popups and I have not found a way to block only the advertising globally yet.

</td>
</tr>
<tr>
<td width="50%" valign="top">

✨ **Cleaner home screen**

Hide promotional banners and floating offers so you see products first.

</td>
<td width="50%" valign="top">

⚙️ **In-app settings**

A "Morphe SHEIN" entry on SHEIN's settings screen opens the mod settings, where you can turn each feature on or off, find everything that acts for you under Automation, and check a short error log you can copy into a report, right inside the app without re-patching.

</td>
</tr>
<tr>
<td width="50%" valign="top">

🎨 **Customize home and profile**

Hide and reorder the sections of your home and profile screens, editing them on a real capture of your own app, just like rearranging your phone's quick panel. You can also hide single buttons inside a section, like just Customer service, without removing the whole row. **Unstable:** the profile part is still being tested and may look odd depending on your account or SHEIN version; you can turn it off in the in-app settings. It is not enabled by default when patching; turn it on only if you want it.

</td>
<td width="50%" valign="top">

📧 **Hide link-your-email banner**

Hide the banner at the top that asks you to link or verify your email or phone for points and promotions. It is on by default and can be turned off in the in-app settings.

</td>
</tr>
<tr>
<td width="50%" valign="top">

🙈 **Hide promoted products**

Hide the promoted products under your profile shortcuts and sponsored rows on the home screen. It follows the profile as SHEIN rebuilds it, recognising product cards and promo banners by how they look, so they stay hidden when the page refreshes. Your searches and categories are not touched. It is off by default; turn it on in the in-app settings.

</td>
<td width="50%" valign="top">

</td>
</tr>
<tr>
<td width="50%" valign="top">

🔒 **No telemetry**

Stops third-party tracking inside the app: Google and Meta statistics and advertising, and AppsFlyer attribution. It is on by default and can be turned off in the in-app settings. Your account, orders and payment are not touched, and SHEIN can still see your activity on its own servers when you use your account.

</td>
<td width="50%" valign="top">

🔗 **Link cleanup**

Copies only the product link, without all the extra information, and the link is the general product link, not the shortened link SHEIN generates to track you. It is on by default and can be turned off in the in-app settings.

</td>
</tr>
<td width="50%" valign="top">

🚪 **Leave checkout without the popup**

Leaving the checkout screen no longer pops up the free-shipping message asking you to confirm again: one back press and you are out, and your cart stays as it is. It is on by default and can be turned off in the in-app settings.

</td>
</tr>
<tr>
<td width="50%" valign="top">

📦 **Shipping protection off by default**

The paid "refund if your parcel is lost or damaged" extra starts unchecked at checkout instead of pre-selected, so you no longer have to untick it yourself. If you tick it, that is respected. It is on by default and can be turned off in the in-app settings.

</td>
<td width="50%" valign="top">

📈 **Cart price history**

A "History" button at the top of your cart opens the list of your items, with the selected ones first. Each item opens its own page with a chart and statistics (start, now, lowest, highest, change and percentage) is stored only on your phone, nothing is sent anywhere, and recording starts the day you install this version. It is on by default, can be turned off in the in-app settings, and each product's history can be deleted from its page. You can also turn on **Background price tracking** in the Cart and checkout section of the in-app settings and customize it: how often it checks (1, 3, 6, 12 or 24 hours) and whether it notifies price drops, rises, both, only a historic low, or nothing. Checks run in the background without opening the app or your cart, and you are only notified when a price changes, as chosen above. Your phone may delay checks if SHEIN is restricted in your battery settings; check your phone battery settings if that happens.

</td>
</tr>
</table>

Most patches are enabled by default; pick only the ones you want when patching, and fine-tune them later from the in-app settings.

### How to use

1. Install [Morphe Manager](https://morphe.software/).
2. Add this repository as a patch source with the one-tap link:
   https://morphe.software/add-source?github=OneMoreKyra/Morphe_Shein

   Or add it manually in Morphe Manager under patch sources:
   ```
   https://github.com/OneMoreKyra/Morphe_Shein
   ```
   You can also download the `.mpp` file from the [latest release](https://github.com/OneMoreKyra/Morphe_Shein/releases) and load it in Morphe yourself.
3. Select the supported SHEIN **15.0.1** app file, choose the patches you want and patch it.
4. Uninstall the Play Store version of SHEIN before installing the patched one, then sign in again.

### Coming soon

These features are **not included yet**. They are planned for upcoming releases:

- ⭐ **Automatic points** — apply your SHEIN points automatically at checkout so they never go to waste.
- 📉 **Price-drop alerts** — get notified when something in your favorites drops in price.
- 🔕 **No forced-update nags** — skip the "update the app" prompts that block your shopping.
- ⏭️ **Skip full-screen promos** — automatically skip countdown offers and sales screens like SHEIN Saver that block the app.
- 🔄 **Newer SHEIN versions** — support for newer app versions as they come out.

### Disclaimer

This project is not affiliated with SHEIN or Morphe. Use it at your own risk.

---

## Español

### Parches

**App:** SHEIN `com.zzkko` · **Versión compatible:** 15.0.1

<table>
<tr>
<td width="50%" valign="top">

🚫 **Disable promo popups** (sin popups promocionales)

Las promociones ya no interrumpen tus compras: ofertas de regalo y crédito, ruletas de premios, invitaciones a clubes, campañas con cuenta atrás y las hojas de oferta que saltan sobre tu carrito y al pagar se cierran solas, salgan donde salgan. Los diálogos que sí necesitas, como iniciar sesión o pagar, no se tocan.

Algunos popups siguen apareciendo por la forma en la que shein los maneja, estoy trabajando activamente en ellos

</td>
<td width="50%" valign="top">

🎟️ **Automatic coupons** (cupones automáticos)

Al abrir el checkout se prueban por ti los códigos disponibles ahí mismo en el checkout, cada uno visible con su resultado en vivo, y se queda el que más te ahorre. También puedes añadir tus propios códigos.

</td>
</tr>
<tr>
<td width="50%" valign="top">

🎁 **Daily rewards** (recompensas diarias)

Reclama automáticamente el check-in diario, los puntos y las recompensas de los juegos mientras estás en la pantalla de recompensas.

</td>
<td width="50%" valign="top">

🙈 **Hide reward and widget popups** (sin popups de recompensas ni de widget)

Salta los popups de "ganaste puntos" y "agrega nuestro widget", además de las ofertas flotantes que te siguen por la app.

Lo mismo que con el anterior, shein activamente añade popups nuevos y aun no encuentro forma de bloquear globalmente solo a la publicidad

</td>
</tr>
<tr>
<td width="50%" valign="top">

✨ **Cleaner home screen** (inicio más limpio)

Oculta los banners promocionales y las ofertas flotantes para ver primero los productos.

</td>
<td width="50%" valign="top">

⚙️ **In-app settings** (ajustes dentro de la app)

Una entrada "Morphe SHEIN" en la pantalla de ajustes de SHEIN abre los ajustes del mod, donde puedes activar o desactivar cada función, encontrar todo lo que actúa por ti en Automatización y revisar un registro corto de errores para copiarlo en un reporte, desde la misma app sin reparchear.

</td>
</tr>
<tr>
<td width="50%" valign="top">

🎨 **Customize home and profile** (inicio y perfil a tu gusto)

Oculta y reordena las secciones de tu inicio y tu perfil, editándolas sobre una captura real de tu propia app, como cuando acomodas el panel rápido de tu teléfono. También puedes ocultar botones sueltos dentro de una sección, como solo Servicio al cliente, sin quitar toda la fila. **Inestable:** la parte del perfil todavía está en pruebas y puede verse rara según tu cuenta o la versión de SHEIN; puedes apagarla en los ajustes dentro de la app. No viene activado por defecto al parchear; actívalo solo si lo quieres.

</td>
<td width="50%" valign="top">

📧 **Hide link-your-email banner** (sin aviso de vincular correo)

Oculta el aviso de arriba que pide vincular o verificar tu correo o teléfono para darte puntos o promociones. Viene activado y se puede desactivar en los ajustes dentro de la app.

</td>
</tr>
<tr>
<td width="50%" valign="top">

🙈 **Hide promoted products** (ocultar productos promocionados)

Oculta los productos promocionados de abajo en tu perfil y las filas patrocinadas del inicio. Sigue tu perfil mientras SHEIN lo reconstruye, reconociendo las tarjetas de producto y los banners por su aspecto, para que sigan ocultos cuando la página se refresca. No toca tus búsquedas ni categorías. Viene desactivado; actívalo en los ajustes dentro de la app.

</td>
<td width="50%" valign="top">

</td>
</tr>
<tr>
<td width="50%" valign="top">

🔒 **No telemetry** (sin telemetría)

Detiene el rastreo de terceros dentro de la app: las estadísticas y la publicidad de Google y Meta, y la atribución de AppsFlyer. Viene activado y se puede apagar en los ajustes dentro de la app. No toca tu cuenta, tus pedidos ni el pago, y SHEIN aún puede ver tu actividad en sus propios servidores cuando usas tu cuenta.

</td>
<td width="50%" valign="top">

🔗 **Link cleanup** (limpieza de links)

Copia únicamente el link de un producto sin copiar toda la información, y el link es el link general del producto, no el link acortado que SHEIN genera para analizarte. Viene activado y se puede apagar en los ajustes dentro de la app.

</td>
</tr>
<tr>
<td width="50%" valign="top">

🚪 **Leave checkout without the popup** (salir del pago sin popup)

Al salir de la pantalla de pago ya no salta el aviso de envío gratis que te pide confirmar otra vez: sales con un solo atrás y tu carrito se queda como está. Viene activado y se puede apagar en los ajustes dentro de la app.

</td>
</tr>
<tr>
<td width="50%" valign="top">

📦 **Shipping protection off by default** (responsabilidad de envío desactivada)

Ese extra pagado de «reembolso si tu paquete se pierde o daña» viene desmarcado al pagar, en vez de venir marcado y tener que desmarcarlo tú. Si tú lo marcas, se respeta. Viene activado y se puede apagar en los ajustes dentro de la app.

</td>
<td width="50%" valign="top">

📈 **Cart price history** (historial de precios del carrito)

Arriba en tu carrito aparece un botón «Historial» que abre la lista de tus productos, con los seleccionados arriba. Cada producto abre su página propia, con gráfica y estadísticas (inicio, ahora, mínimo, máximo, cambio y porcentaje) se guarda solo en tu teléfono, no se envía a ningún sitio y empieza a registrar desde el día que instalas esta versión. Viene activado, se puede apagar en los ajustes dentro de la app y el historial de cada producto se puede borrar desde su página. También puedes activar el **Rastreo de precios en segundo plano** en la sección Carrito y pago de los ajustes dentro de la app y personalizarlo: cada cuánto revisa (1, 3, 6, 12 o 24 horas) y si avisa de bajadas, subidas, ambas, solo un precio histórico o nada. La revisión se hace en segundo plano sin abrir la app ni el carrito, y solo te avisa si un precio cambia, según lo que elegiste. Tu teléfono puede retrasar la revisión si SHEIN está restringida en batería; revisa los ajustes de batería de tu teléfono si pasa.

</td>
</tr>
</table>

La mayoría de los parches vienen activados por defecto; elige solo los que quieras al parchear y ajústalos después desde los ajustes dentro de la app.

### Cómo usarlo

1. Instala [Morphe Manager](https://morphe.software/).
2. Añade este repositorio como fuente de parches con el enlace de un toque:
   https://morphe.software/add-source?github=OneMoreKyra/Morphe_Shein

   O añádelo manualmente en Morphe Manager, en las fuentes de parches:
   ```
   https://github.com/OneMoreKyra/Morphe_Shein
   ```
   También puedes descargar el archivo `.mpp` desde la [última versión publicada](https://github.com/OneMoreKyra/Morphe_Shein/releases) y cargarlo tú en Morphe.
3. Elige el archivo de SHEIN **15.0.1** compatible, selecciona los parches que quieras y parchea.
4. Desinstala la versión de SHEIN de Play Store antes de instalar la parcheada y vuelve a iniciar sesión.

### Próximamente

Estas funciones **todavía no están incluidas**. Están planeadas para próximas versiones:

- ⭐ **Puntos automáticos** — aplicar tus puntos de SHEIN automáticamente al pagar para que nunca se desperdicien.
- 📉 **Avisos de bajada de precio** — enterarte cuando algo de tus favoritos baje de precio.
- 🔕 **Sin avisos de actualización forzada** — saltar los mensajes de "actualiza la app" que bloquean tus compras.
- ⏭️ **Saltar promociones de pantalla completa** — omitir automáticamente las ofertas con cuenta atrás y las pantallas de ventas como SHEIN Saver que bloquean la app.
- 🔄 **Versiones nuevas de SHEIN** — compatibilidad con las versiones nuevas de la app conforme salgan.

### Aviso

Este proyecto no está afiliado a SHEIN ni a Morphe. Úsalo bajo tu propio riesgo.
