"""Video 13 · Consultas y cierre: Baja en Intelisis (no marca nada como dado de baja)."""
from comun import Video

with Video("13-baja-en-intelisis", titulo="Baja en Intelisis", modulo="Farmacia · Consultas y cierre") as v:
    v.ir("/farmacia")
    v.decir("En este video vas a preparar la baja del día en Intelisis.")
    v.clic("nav >> text=Consultas y cierre")
    v.clic("nav >> text=Baja en Intelisis", pausa=2000)
    v.decir("SICOMED junta todo lo entregado en el día, por clave y lote, para dar una sola baja por volumen en Intelisis.")
    v.decir("Importante: SICOMED no escribe en Intelisis. La baja la captura la persona responsable.")
    v.decir("Elige el día, o un periodo con Desde y Hasta.", en="#dia")
    v.decir("El resumen lo puedes imprimir o descargar en Excel.", en="button:has-text('Descargar Excel')")
    v.decir("Esto es lo que se captura en Intelisis como Consumo Farmacia.", en="text=Consumo de pacientes")
    v.decir("Lo de Hospitalización y Quirófano ya va en la baja de su área: no se captura aquí otra vez.",
            en="text=Ya van en la baja de su área")
    v.decir("Las bajas por caducidad o daño van aparte, porque no son consumo.", en="text=Bajas por caducidad o daño")
    v.decir("Cuando ya lo capturaste, escribe el folio del movimiento de Intelisis, si lo tienes, y marca Dado de baja en Intelisis.",
            en="#folio")
    v.decir("Por último, Verificar con Intelisis compara lo de SICOMED contra lo que se capturó en Intelisis, y te marca las diferencias.",
            en="button:has-text('Verificar con Intelisis')")
    v.decir("Así el inventario de SICOMED y el de Intelisis siempre cuadran.")
