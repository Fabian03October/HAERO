"""Video 17 · Abasto e inventario: Entrada directa (no guarda nada)."""
from comun import Video

with Video("17-entrada-directa", titulo="Entrada directa", modulo="Farmacia · Abasto e inventario") as v:
    v.ir("/farmacia")
    v.decir("En este video vas a ver la Entrada directa.")
    v.clic("nav >> text=Abasto e inventario")
    v.clic("nav >> text=Entrada directa", pausa=1500)
    v.decir("Sirve mientras Almacén no use SICOMED: para meter al inventario de Farmacia lo que llegó sin un despacho en el sistema.")
    v.decir("Paso uno: escanea la caja. Si es un código GS1, el lote y la caducidad se llenan solos.",
            en="[placeholder='Escanea y presiona Enter']")
    v.decir("Si la caja no trae código, búscala por clave o nombre.", en="button:has-text('Búscala por clave o nombre')")
    v.escribir("[placeholder='Escanea y presiona Enter']", "7501008491012", enter=True, pausa=1500)
    v.decir("En cuanto SICOMED sabe la clave, te pregunta de qué lote es la caja, con los lotes que ya hay en Farmacia.",
            en=".lotes-existentes")
    v.decir("Si es uno de esos, tócalo: el lote, la caducidad y el estante se llenan solos, y solo pones la cantidad.")
    v.decir("Si es un lote nuevo, da clic en Es otro lote y escríbelo tal como viene en la caja.",
            en="button:has-text('Es otro lote')")
    v.decir("Si escribes un lote parecido a uno que ya existe, por ejemplo con o sin el fondo, SICOMED te avisa para que no se duplique.")
    v.clic("text=Pegar lista", pausa=800)
    v.decir("Si son muchas, puedes pegar una lista: clave, lote, caducidad y piezas, separados por una barra.",
            en="details[open] textarea")
    v.clic("text=Pegar lista", pausa=600)
    v.decir("Escribe las piezas y el estante donde la vas a guardar.", en="[placeholder='Ej. A3']")
    v.decir("Abajo ves lo que va a entrar. Revisa y guarda: se suma a Existencias y queda registrado quién, cuándo y por qué.",
            en="text=Lo que va a entrar")
    v.decir("Aquí aparecen las entradas que quedaron pendientes de estante o de código. Complétalas en cuanto puedas.",
            en="text=Pendientes de estante y código")
    v.decir("Así el inventario de Farmacia refleja lo que de verdad llegó.")
