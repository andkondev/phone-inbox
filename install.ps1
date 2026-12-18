param(
    [string]$Adapter = 'Wi-Fi',
    [ValidateRange(1024,49151)][int]$Port = 38471,
    [switch]$CheckOnly
)
$ErrorActionPreference = 'Stop'
$base = Join-Path $env:LOCALAPPDATA 'PhoneInbox'
$desktop = [Environment]::GetFolderPath('DesktopDirectory')
$inbox = (New-Object -ComObject Shell.Application).NameSpace('shell:Downloads').Self.Path
if (!$inbox -or !(Test-Path -LiteralPath $inbox -PathType Container)) {throw 'Windows Downloads folder unavailable'}
if ((Get-Item -LiteralPath $inbox).Attributes -band [IO.FileAttributes]::ReparsePoint) {throw 'Unsafe Downloads folder'}
$links = @((Join-Path $desktop 'Pair Phone.lnk'),(Join-Path ([Environment]::GetFolderPath('Startup')) 'Phone Inbox.lnk'))
$py = (Get-Command python.exe).Source
$pyw = Join-Path (Split-Path $py) 'pythonw.exe'
if (!(Test-Path $pyw)) {throw 'Python for Windows required'}
$node = (Get-Command node.exe).Source
& $py -c 'import tkinter, cryptography, PIL, segno'
if ($LASTEXITCODE) {throw 'Install the Python dependencies first. See SETUP.md.'}
$net = @(Get-NetIPConfiguration | Where-Object { $_.InterfaceAlias -eq $Adapter })
if ($net.Count -ne 1) {throw 'Specify one connected home interface with -Adapter.'}
$net = $net[0]
$profile = Get-NetConnectionProfile -InterfaceIndex $net.InterfaceIndex
if ($profile.NetworkCategory -ne 'Private' -or !$profile.Name) {throw 'Only use a trusted private home network.'}
$addresses = @($net.IPv4Address | Where-Object {
    $_.PrefixLength -eq 24 -and $_.IPAddress -match '^(10\.|172\.(1[6-9]|2[0-9]|3[01])\.|192\.168\.)'
})
if ($addresses.Count -ne 1 -or @($net.IPv4DefaultGateway).Count -ne 1) {throw 'Requires one private /24 IPv4 address and a gateway.'}
$ip = $addresses[0].IPAddress
$gateway = $net.IPv4DefaultGateway.NextHop
$router = (Get-NetNeighbor -InterfaceIndex $net.InterfaceIndex -IPAddress $gateway).LinkLayerAddress
$mac = $net.NetAdapter.MacAddress
foreach ($address in @($router,$mac)) {
    if ($address -notmatch '^([0-9A-F]{2}-){5}[0-9A-F]{2}$' -or $address -eq '00-00-00-00-00-00') {
        throw 'Could not identify this network. Check the home connection.'
    }
}
$probe = [Net.Sockets.Socket]::new([Net.Sockets.AddressFamily]::InterNetwork,[Net.Sockets.SocketType]::Stream,[Net.Sockets.ProtocolType]::Tcp)
try {
    $probe.ExclusiveAddressUse = $true
    $probe.Bind([Net.IPEndPoint]::new([ipaddress]$ip,$Port))
} finally { $probe.Dispose() }
$cfg = [ordered]@{
    ip=$ip; port=$Port; network=$profile.Name; adapter=$net.InterfaceAlias
    gateway=$gateway; router=$router; mac=$mac.ToLowerInvariant().Replace('-',':')
    inbox=$inbox; links=$links; node=$node
}
if ($CheckOnly) {Write-Output 'Network, dependencies and port checked. No installation performed.'; return}
foreach ($item in @($base)+$links) {
    if (Test-Path -LiteralPath $item) {throw "Already present: $item"}
}
New-Item -ItemType Directory -Path $base | Out-Null
$owner = [Security.Principal.WindowsIdentity]::GetCurrent().User.Value
icacls.exe $base /inheritance:r /grant:r "*$($owner):(OI)(CI)F" '*S-1-5-18:(OI)(CI)F' | Out-Null
if ($LASTEXITCODE) {throw 'Cannot protect local pairing files'}
foreach ($file in 'index.html','client.js','receiver.cjs','home.js','manage.py','README.md','SETUP.md','LICENSE') {
    Copy-Item -LiteralPath (Join-Path $PSScriptRoot $file) -Destination $base -Recurse
}
$cfg | ConvertTo-Json | Set-Content -Encoding UTF8 -LiteralPath "$base\config.json"
& $py "$base\manage.py" init
if ($LASTEXITCODE) {throw 'Initialization failed'}
$shell = New-Object -ComObject WScript.Shell
foreach ($i in 0,1) {
    $link = $shell.CreateShortcut($links[$i])
    $link.TargetPath = $pyw
    $link.Arguments = '"' + "$base\manage.py" + '" ' + @('pair','start')[$i]
    $link.WorkingDirectory = $base
    $link.IconLocation = "$base\icon.ico,0"
    $link.Save()
}
Start-Process -FilePath $pyw -ArgumentList ('"'+$base+'\manage.py" start') -WindowStyle Hidden
