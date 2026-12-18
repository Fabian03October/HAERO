"""Video 11 · Abasto e inventario: Caducados y mermas (no crea actas)."""
from comun import Video

with Video("11-caducados-y-mermas", titulo="Caducados y mermas", modulo="Farmacia · Abasto e inventario") as v:
    v.ir("/farmacia")
    v.decir("En este video vas a ver lo que salió del inventario por caducidad o por daño.")
    v.clic("nav >> text=Abasto e inventario")
    v.clic("nav >> text=Caducados y mermas", pausa=1500)
    v.decir("Lo que caduca pasa solo a esta lista a las doce de la noche del día que caduca. Desde ese momento ya no se puede entregar.")
    v.decir("Arriba está lo que tienes que entregar físicamente a Almacén: lo caducado y lo dañado.", en="text=Entregar a Almacén")
    v.decir("Marca lo que vas a entregar y da clic en Crear acta y entregar a Almacén. SICOMED genera el acta.",
            en="button:has-text('Crear acta y entregar a Almacén')")
    deshacer = v.page.locator("button:has-text('↩ Deshacer')")
    if deshacer.count():
        v.decir("Si un acta se hizo por error, da clic en Deshacer y escribe por qué. Sus lotes regresan a pendientes de entregar.",
                en=deshacer.first)
    v.decir("Abajo puedes filtrar: caducados, daños y extravíos, o todas, y por fechas.", en="main button:has-text('Daños y extravíos')")
    v.clic("main button:has-text('Daños y extravíos')", pausa=1500)
    v.decir("El reporte en PDF trae espacio para firmas y sello. También lo puedes bajar en Excel.", en="button:has-text('Reporte PDF')")
    v.decir("Así queda registrado todo lo que sale del inventario sin ser consumo de pacientes.")
