# Plan: que nada de lo que compartes te delate

Escrito el 26 de diciembre de 2026, con la versión 1.2.

**Hecho, para la próxima versión:** [el laboratorio](lab/LABORATORIO.md) que ataca a Careta y le pone nota con cada cambio, y arreglar lo que más delataba.
**La 1.5 saca 7 de 100 y la próxima, 76 (con 10 de margen).** Las copias llevan ahora el ISO, la exposición, el brillo y el enfoque que habría puesto su móvil, no los
de la foto original, y las verticales de Samsung se guardan tumbadas, como hace la cámara. Falta conseguir más fotos de los móviles con pocas.

También para la próxima: medir cuántas caras se escapan, y que se escapen menos. En 538 fotos públicas difíciles, casi
todas de grupos y multitudes, con 5.779 caras marcadas a mano:

| Alto de la cara | Se escapaban en la 1.5 | Se escapan ahora |
|---|---|---|
| 80 puntos o más | 8 % (3 % si está nítida y sin nada delante) | 5 % (1 %) |
| De 40 a 80 | 12 % (5 %) | 9 % (3 %) |
| De 24 a 40 | 19 % | 12 % |
| De 16 a 24 | 32 % | 19 % |
| De 10 a 16 | 55 % | 28 % |

A cambio, donde nadie marcó una cara Careta propone algo más de una marca por foto; antes, una de cada tres fotos. En una muestra de 70 de las
dudosas, unas 30 eran cabezas de verdad, de espaldas o borrosas. Lo que más falta: caras de perfil, tapadas a medias y muy pequeñas.

**Hecho en la 1.5:** guardar la copia sin compartirla, un editor para tapar cualquier parte de una foto (cuadro, óvalo, pincel,
careta y difuminado, con deshacer y rehacer), carpetas vigiladas a medida, mover la hora lo que quieras, y GIF, WebP y PNG
animados que siguen moviéndose.

**Hecho en la 1.4.1:** código abierto con licencia AGPL 3.0, [demo en el navegador](https://luk4sk4.github.io/careta/) y vídeo. Dos
fallos que salieron al grabarlo: una foto podía quedarse sin copia si la cámara la guardaba mientras se acababa otra, e Inicio repetía la
última foto en vez de enseñar la nueva.

**Hecho en la 1.4:** fotos HEIC, con movimiento y HDR; de 10 a 15 móviles y de 16 a 44 ciudades, comprobadas en el mapa; y
cada copia escrita como lo hacía ese móvil el día de la foto, no solo como lo hace un modelo. **Falta de esas etapas:** una semana de uso en
tu móvil.

**Hecho en la 1.3:** tapar caras y textos en las fotos, primera versión de `delator`, archivo y compresión propios de cada
móvil (comparados con fotos reales de los 10, o de su versión para otra región), app en español y tests del motor en GitHub. El análisis de abajo describe la 1.2.

## La meta

Hoy Careta cambia los metadatos de un archivo. La meta es mayor: **ser la última puerta antes de que algo salga de tu
teléfono, y comprobar con ataques de verdad que lo que sale no lleva hasta ti.** Eso incluye la etiqueta del archivo, lo que
se ve, lo que se oye y cómo está escrito.

La palabra importante es *comprobar*. Muchas apps dicen que protegen; Careta se ataca a sí misma antes de decirlo.

Es una app personal. Como mucho se publicará en F-Droid: sin tiendas comerciales, concursos ni subvenciones.

## Dónde estamos

**Apps parecidas.** En F-Droid hay dos muy activas, y las dos cubren más formatos de imagen que nosotros.

| | [MetaJammer](https://f-droid.org/en/packages/com.heronikostudios.metajammer/) 0.6.2 | [EXIF Remove](https://f-droid.org/en/packages/si.jakobkreft.exifremove/) 1.4 | Careta 1.2 |
|---|---|---|---|
| Fotos, vídeos MP4 y MOV | Sí, también HEIC y SVG | Sí, también HEIC y AVIF | Sí, y la copia de una foto sale en JPEG |
| Audio | MP3, OGG | No lo menciona | No |
| PDF | Metadatos y anotaciones | No lo menciona | También texto tapado, invisible y recortes |
| Word, Excel, PowerPoint | No lo menciona | No lo menciona | Sí |
| Datos falsos | Perfiles de cámara y lugares | Valores al azar | Una identidad al mes con móvil, ciudad, hora y nombre que encajan |

Competir en número de formatos sería una carrera que no compensa. Nuestra ventaja es la **identidad coherente**, los
**documentos** y que cada copia **se comprueba antes de salir**.

**Amenazas que hoy no cubrimos.**

1. **La imagen misma.** Un estudio de 25 modelos de IA acertó el lugar en el
   [61 % de las fotos parecidas a las de redes sociales](https://arxiv.org/abs/2508.19967). Sin GPS y sin metadatos.
2. **La huella del sensor.** Un trabajo de octubre de 2026 con 30 móviles recientes sugiere que
   [sigue presente](https://arxiv.org/abs/2610.25438) pese al procesado moderno, aunque en condiciones controladas.
3. **Nuestras propias copias.** Careta guarda todos los JPEG con la misma compresión (calidad 95). En las tres fotos reales
   que he podido mirar, un Samsung usa tablas propias y un Pixel 8 usa calidad 90. Con
   [ese dato y la estructura del archivo](https://farid.berkeley.edu/downloads/publications/tifs11a.pdf) se distinguen
   cámaras desde hace años, así que un experto puede ver que la copia no sale del móvil que dice.
4. **Nuestra lista de identidades.** Eran 10 móviles y 16 ciudades (15 y 44 en la 1.4), todas de Francia e Italia. Si se publica
   en F-Droid, el código estará a la vista y esa lista corta será su firma.
5. **Las fotos firmadas.** El [Pixel 10 firma las fotos de su cámara](https://blog.google/security/pixel-android-trusted-images-c2pa-content-credentials/).
   Una copia que diga ser de un Pixel 10 sin firma sería sospechosa. No falsificaremos firmas: la lista solo tendrá móviles que no firman.

## Las cinco apuestas

### 1. El laboratorio que ataca a Careta

Una herramienta aparte, `delator`, que recibe un archivo y dice todo lo que puede deducir de él: metadatos, incoherencias
entre ellos, tablas de compresión, estructura del vídeo, huella del sensor y lugar según una IA. Se ejecuta con cada cambio
del código y da una puntuación, así que se ve si cada versión protege más o menos que la anterior.

- Empieza por arreglar los puntos 3 y 4 de arriba: compresión propia de cada móvil y una lista de móviles y ciudades mucho
  más larga, elegida según lo comunes que son.
- **Hecho cuando** un clasificador entrenado para distinguir copias de Careta y fotos reales del mismo modelo acierta poco
  más que tirando una moneda: 80 puntos o más en [el laboratorio](lab/LABORATORIO.md), que es acertar 6 de cada 10 veces. Los bloques privados de cada fabricante van
  aparte, porque Careta no los inventa y quien los busque la distingue siempre.

### 2. Lo que se ve y lo que se oye

Antes de compartir, Careta marca caras, matrículas, carteles, pantallas, documentos y pistas del lugar, y propone taparlos.
Tú decides con un toque. Lo tapado se borra de los píxeles; un desenfoque normal a veces se puede deshacer, así que el de Careta solo guarda
  unos pocos colores medios con errores al azar.

- Todo dentro del móvil, sin permiso de internet, y con modelos abiertos para poder estar en F-Droid.
- Después, lo mismo en vídeo siguiendo cada cara entre fotogramas, y cambiar la voz.
- Los filtros invisibles contra IA ([GeoShield](https://arxiv.org/abs/2508.03209)) son un experimento, no una promesa:
  [trabajos posteriores](https://arxiv.org/pdf/2610.30439) dicen que funcionan mal al cambiar de modelo.
- **Hecho cuando** el laboratorio mide cuánto baja el acierto de una IA que busca el lugar, y cuántas caras se escapan.

### 3. En medio de todo el teléfono

Hoy tienes que acordarte de compartir a través de Careta. La meta es que no haga falta:

- **Como origen de fotos.** Cuando otra app pide un archivo, Careta aparece como una carpeta más y entrega la copia, no el
  original. Solo sirve en las apps que abren el selector de archivos; el selector de fotos de Android no deja entrar a cualquiera.
- **Como cámara.** Una foto hecha dentro de Careta nace ya sin datos y el original no llega a existir.
- **Más cosas que compartir.** Enlaces con seguimiento y contactos. El texto pegado y las notas de voz ya están.
- **Medir la voz nueva y la forma de escribir.** Falta saber cuántas veces un programa sigue reconociendo a la persona. Hace falta un modelo que
  compare voces y grabaciones y textos de muchas personas.
- **Reglas que aprenden.** Si a una app siempre le mandas fotos sin nada, Careta propone dejarlo fijo.
- **Hecho cuando** pasas un mes sin mandar un original por descuido.

### 4. Identidades que viven

- Una rutina creíble: casa, trabajo, fines de semana y algún viaje, para que cien fotos seguidas cuenten una vida posible.
- Una identidad distinta para cada app, que nunca se cruza con las otras.
- Un historial de qué sabe cada app de cada identidad, y un aviso si vas a contradecirla.
- **Hecho cuando** el laboratorio analiza un año entero de copias juntas y no encuentra contradicciones.

### 5. Cómo escribes

Tu forma de escribir también te identifica, y [las IA lo hacen cada vez mejor](https://arxiv.org/html/2602.23079). Careta avisaría de
frases que te señalan y propondría otras, sin salir del móvil. Es la apuesta más incierta y va la última.

## El orden

| Etapa | Qué incluye | Pasa a la siguiente cuando |
|---|---|---|
| **1.3 Base** | Probar la 1.2 en tu móvil. Tests automáticos en GitHub. App en español. HEIC, fotos con movimiento y HDR | Una semana de uso diario sin fallos |
| **1.5 Laboratorio** | `delator`, compresión por móvil, lista ampliada | Hay una puntuación y sube |
| **1.7 En medio** | Origen de fotos para otras apps, audio, enlaces y cámara propia | Un mes sin mandar un original por descuido |
| **2.0 Lo que se ve** | Caras, matrículas, carteles y pistas del lugar, en fotos y luego en vídeo | El laboratorio mide cuánto baja el acierto |
| **2.5 Identidades** | Rutinas, una por app, historial de lo que sabe cada una | Un año de copias sin contradicciones |
| **3.0 Todo** | Voz y forma de escribir | |
| **F-Droid** | Opcional, desde la 1.5: compilación repetible (la licencia libre y el código público ya están) | Tú decides si se publica |

El laboratorio va antes que las funciones vistosas porque decide si lo demás funciona de verdad.

No pongo fechas porque no sé cuántas horas le puedes dedicar.

**Si llega a F-Droid** falta que la [compilación se pueda repetir](https://f-droid.org/docs/Reproducible_Builds/) con el mismo resultado. Ojo con una fecha
externa: durante 2027 Google quiere [exigir desarrolladores verificados](https://support.google.com/android-developer-console/answer/16561738?hl=en)
en los móviles certificados de todo el mundo. Las demás apps necesitarán un permiso especial en los ajustes o instalarse
por cable. La cuenta gratuita de Google cubre hasta 50 dispositivos sin documento de identidad.

## Lo que Careta no hará

Una herramienta que inventa datos también puede servir para engañar. Estos límites son parte del diseño:

- No imita a personas reales ni usa la huella de una cámara ajena.
- No falsifica firmas digitales, credenciales de contenido, documentos oficiales ni sellos.
- No cambia lo que dice un documento ni lo que muestra una foto, salvo para tapar y para escribir encima para quién es la copia.
- Explica en la app que una copia no sirve como prueba de nada.

## Riesgos

| Riesgo | Qué hacemos |
|---|---|
| La huella del sensor no se puede quitar sin estropear la foto | El laboratorio lo mide pronto. Si no se puede, se dice claramente |
| Una sola persona no llega a todo | Cada etapa sirve por sí sola, aunque no haya siguiente |
| Los modelos de IA hacen la app pesada o lenta | Careta no tiene internet para descargarlos, así que irían en una segunda versión de la app, más grande. Se mide en tu móvil |
| Prometer de más y que alguien se fíe en una situación grave | Las cifras y los límites van en la propia app |

## Los tres primeros pasos

1. Usar la 1.2 a diario en tu móvil con vídeos y fotos de su cámara, y apuntar lo que falle.
2. Tests automáticos en GitHub y la app en español.
3. Primera versión de `delator`: metadatos, coherencia y tablas de compresión. Con ella, arreglar la compresión de las copias.
