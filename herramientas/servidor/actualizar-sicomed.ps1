# SICOMED en el servidor del hospital: se actualiza solo con cada versión que GitHub publica (rama farmacia-backend)
# y vuelve a levantar el backend si se cayó. Lo arranca actualizar-sicomed.bat (en la carpeta Inicio de Windows).
# Compatible con Windows Server 2012 R2 (PowerShell 4). No necesita permisos de administrador.
#
# Cada 5 minutos:
#  1. Si el backend no está corriendo, lo levanta con iniciar.bat.
#  2. Si hay una versión nueva en GitHub: la baja; si trae migraciones nuevas, respalda la base; detiene el backend,
#     cambia el .jar y el frontend, y lo vuelve a levantar.
#  3. Si no arranca en 5 minutos, regresa al .jar y frontend anteriores (y anota qué pasó).
# Bitácora: E:\SICOMED\actualizaciones\actualizaciones.log
param([int]$Minutos = 5)

$ErrorActionPreference = 'Stop'
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
Add-Type -AssemblyName System.IO.Compression.FileSystem

$Raiz = 'E:\SICOMED'
$Backend = "$Raiz\backend"
$NombreJar = 'backend-0.0.1-SNAPSHOT.jar'
$Jar = "$Backend\$NombreJar"
$Frontend = "$Raiz\frontend"
$Trabajo = "$Raiz\actualizaciones"
$Instalada = "$Trabajo\version-instalada.txt"
$Fallidas = "$Trabajo\versiones-fallidas.txt"
$Bitacora = "$Trabajo\actualizaciones.log"
$Api = 'https://api.github.com/repos/Fabian03October/HAERO/releases/latest'
$Encabezados = @{ 'User-Agent' = 'sicomed-servidor' }
$Puerto = 8080

New-Item -ItemType Directory -Force $Trabajo | Out-Null

function Anotar([string]$texto) {
    $linea = "$(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')  $texto"
    Add-Content -Path $Bitacora -Value $linea
    Write-Host $linea
}

# El backend: el java.exe con el jar en su línea de comando y también el que escucha en el puerto (si se levantó
# desde otra ventana, Windows a veces no deja leer su línea de comando y solo se encontraba por el puerto).
function ProcesoBackend {
    $ids = @(Get-CimInstance Win32_Process -Filter "Name='java.exe'" | Where-Object { $_.CommandLine -like "*$NombreJar*" } | ForEach-Object { $_.ProcessId })
    try { $ids += @(Get-NetTCPConnection -LocalPort $Puerto -State Listen -ErrorAction Stop | ForEach-Object { $_.OwningProcess }) } catch {}
    $ids | Where-Object { $_ } | Select-Object -Unique | ForEach-Object { [pscustomobject]@{ ProcessId = $_ } }
}

function Detener {
    ProcesoBackend | ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
    Start-Sleep -Seconds 5
}

function Iniciar {
    Start-Process -FilePath "$Backend\iniciar.bat" -WorkingDirectory $Backend -WindowStyle Minimized
}

# nginx sirve las pantallas en 8090; si el servidor se reinició no arranca solo.
$Nginx = "$Raiz\nginx"
function PuertoAbierto([int]$puerto) {
    try {
        $cliente = New-Object Net.Sockets.TcpClient
        $cliente.Connect('127.0.0.1', $puerto)
        $cliente.Close()
        return $true
    } catch {
        return $false
    }
}

# El puerto se abre cuando Spring ya terminó de arrancar (después de las migraciones).
function Arriba([int]$segundos) {
    $fin = (Get-Date).AddSeconds($segundos)
    while ((Get-Date) -lt $fin) {
        try {
            $cliente = New-Object Net.Sockets.TcpClient
            $cliente.Connect('127.0.0.1', $Puerto)
            $cliente.Close()
            return $true
        } catch {
            Start-Sleep -Seconds 5
        }
    }
    return $false
}

# jdbc:sqlserver://host[\instancia][:puerto];instanceName=..;portNumber=..  ->  host,puerto  o  host\instancia
function ServidorDeUrl([string]$url) {
    if ($url -notmatch '^jdbc:sqlserver://([^;]*)') { throw "DB_URL no es de SQL Server" }
    $hostParte = $Matches[1] -replace '\\\\', '\'
    $puerto = if ($hostParte -match ':(\d+)$') { $Matches[1] } elseif ($url -match '(?i);portNumber=(\d+)') { $Matches[1] } else { '' }
    $hostParte = $hostParte -replace ':\d+$', ''
    if (-not $hostParte) { $hostParte = 'localhost' }
    $instancia = if ($hostParte -match '\\(.+)$') { $Matches[1] } elseif ($url -match '(?i);instanceName=([^;]+)') { $Matches[1] } else { '' }
    $hostParte = $hostParte -replace '\\.*$', ''
    if ($puerto) { return "$hostParte,$puerto" }
    if ($instancia) { return "$hostParte\$instancia" }
    return $hostParte
}

# Conexión a la base con los mismos datos de iniciar.bat (DB_URL, DB_USERNAME, DB_PASSWORD).
function ConexionBase {
    $bat = Get-Content "$Backend\iniciar.bat" -Raw
    $valor = { param($n) if ($bat -match "(?im)^\s*set\s+`"?$n=([^`"\r\n]*)") { $Matches[1].Trim() } else { throw "No encontré $n en iniciar.bat" } }
    $url = & $valor 'DB_URL'
    $servidor = ServidorDeUrl $url
    $base = if ($url -match '(?i)databaseName=([^;]+)') { $Matches[1] } else { 'farmacia' }
    $cn = New-Object System.Data.SqlClient.SqlConnection("Server=$servidor;Database=$base;User ID=$(& $valor 'DB_USERNAME');Password=$(& $valor 'DB_PASSWORD');Connect Timeout=15")
    $cn.Open()
    return @{ Conexion = $cn; Base = $base }
}

function UltimaMigracionDeLaBase {
    $c = ConexionBase
    try {
        $cmd = $c.Conexion.CreateCommand()
        $cmd.CommandText = "SELECT MAX(TRY_CAST(version AS int)) FROM flyway_schema_history WHERE success = 1"
        $r = $cmd.ExecuteScalar()
        if ($r -is [DBNull]) { return 0 } else { return [int]$r }
    } finally { $c.Conexion.Close() }
}

# Sin ruta: queda en la carpeta de respaldos de SQL Server (donde están los demás respaldos).
function Respaldar([string]$archivo) {
    $c = ConexionBase
    try {
        $cmd = $c.Conexion.CreateCommand()
        $cmd.CommandTimeout = 900
        $cmd.CommandText = "BACKUP DATABASE [$($c.Base)] TO DISK = N'$archivo' WITH COPY_ONLY, INIT"
        [void]$cmd.ExecuteNonQuery()
    } finally { $c.Conexion.Close() }
}

function Restaurar([string]$anteriorJar, [string]$anteriorFrontend) {
    Detener
    Copy-Item $anteriorJar $Jar -Force
    Get-ChildItem $Frontend | Remove-Item -Recurse -Force
    Copy-Item "$anteriorFrontend\*" $Frontend -Recurse -Force
    Iniciar
    if (Arriba 300) { Anotar 'Se regresó a la versión anterior y ya está arriba.' }
    else { Anotar 'ATENCIÓN: tampoco arrancó la versión anterior. Revisa E:\SICOMED\backend\backend.log.' }
}

function Instalar($version) {
    $tag = $version.tag_name
    $carpeta = "$Trabajo\$tag"
    New-Item -ItemType Directory -Force $carpeta | Out-Null
    Anotar "Versión nueva en GitHub: $tag ($($version.body)). Descargando…"
    foreach ($archivo in $version.assets) {
        Invoke-WebRequest -Uri $archivo.browser_download_url -OutFile "$carpeta\$($archivo.name)" -Headers $Encabezados -UseBasicParsing
    }
    foreach ($necesario in @($NombreJar, 'frontend.zip', 'migracion.txt')) {
        if (-not (Test-Path "$carpeta\$necesario")) { throw "La versión $tag viene sin $necesario" }
    }

    # Migraciones nuevas: primero un respaldo de la base (si falla el respaldo, no se instala).
    $migracion = [int](Get-Content "$carpeta\migracion.txt" -Raw).Trim()
    $deLaBase = UltimaMigracionDeLaBase
    if ($migracion -gt $deLaBase) {
        $respaldo = "farmacia_auto_antes_V$($migracion)_$(Get-Date -Format 'yyyyMMdd_HHmm').bak"
        Anotar "Trae migraciones nuevas (la base va en V$deLaBase, esta trae hasta V$migracion). Respaldando: $respaldo"
        Respaldar $respaldo
    }

    # Copia de lo que está corriendo, para regresar si la nueva no arranca.
    $anteriorJar = "$Trabajo\anterior-$NombreJar"
    $anteriorFrontend = "$Trabajo\anterior-frontend"
    Copy-Item $Jar $anteriorJar -Force
    if (Test-Path $anteriorFrontend) { Remove-Item $anteriorFrontend -Recurse -Force }
    Copy-Item $Frontend $anteriorFrontend -Recurse

    Anotar "Instalando ${tag}: se detiene el backend unos minutos."
    Detener
    # Nunca se cambia el jar con el backend corriendo: Java ya no encuentra sus clases y se traba (error 504).
    if (PuertoAbierto $Puerto) {
        Anotar "No se pudo detener el backend (puerto $Puerto ocupado): no se instala $($version.tag_name). Cierra el backend y se reintenta en 5 min."
        return
    }
    Copy-Item "$carpeta\$NombreJar" $Jar -Force
    Get-ChildItem $Frontend | Remove-Item -Recurse -Force
    [IO.Compression.ZipFile]::ExtractToDirectory("$carpeta\frontend.zip", $Frontend)
    Iniciar

    if (Arriba 300) {
        Set-Content $Instalada $tag
        Anotar "Listo: $tag instalada y arriba."
        # Solo se guardan las 3 descargas más recientes.
        Get-ChildItem $Trabajo -Directory -Filter 'sicomed-*' | Sort-Object LastWriteTime -Descending | Select-Object -Skip 3 | Remove-Item -Recurse -Force
    } else {
        Add-Content $Fallidas $tag
        Anotar "ERROR: $tag no arrancó en 5 minutos (ver backend.log). Se regresa a la anterior y esta versión ya no se reintenta."
        if ($migracion -gt $deLaBase) { Anotar "OJO: traía migraciones; si la anterior no arranca, restaura el respaldo $respaldo." }
        Restaurar $anteriorJar $anteriorFrontend
    }
}

Anotar "Actualización automática encendida (revisa cada $Minutos min)."
while ($true) {
    try {
        if (-not (PuertoAbierto 8090)) {
            Anotar 'nginx no estaba corriendo (pantallas en 8090): se levanta.'
            Start-Process -FilePath "$Nginx\nginx.exe" -WorkingDirectory $Nginx -WindowStyle Hidden
        }
        # Si el puerto ya contesta, el backend está arriba aunque no se vea su proceso (lo arrancó otro usuario).
        if (-not (PuertoAbierto $Puerto) -and -not (ProcesoBackend)) {
            Anotar 'El backend no estaba corriendo: se levanta.'
            Iniciar
            if (-not (Arriba 300)) { Anotar 'No arrancó en 5 minutos: revisa E:\SICOMED\backend\backend.log.' }
        }
        $version = Invoke-RestMethod -Uri $Api -Headers $Encabezados
        # Ojo: PowerShell no distingue mayúsculas; un $instalada aquí borraría la ruta $Instalada.
        $tagInstalado = if (Test-Path $Instalada) { (Get-Content $Instalada -Raw).Trim() } else { '' }
        $tagsFallidos = if (Test-Path $Fallidas) { Get-Content $Fallidas } else { @() }
        if ($version.tag_name -ne $tagInstalado -and $tagsFallidos -notcontains $version.tag_name) {
            Instalar $version
        }
    } catch {
        Anotar "Error: $($_.Exception.Message)"
    }
    Start-Sleep -Seconds ($Minutos * 60)
}
