# Prints ALL web ports the DSH workbench may listen on (one per line), sorted.
# Include every desktop-host process, not just the first: the plugin's own
# minter is also a desktop-host process (port 8090), while the real workbench
# is usually another desktop-host process with a random loopback port.
# CLI/node `dsh web` processes are included as well for non-desktop launches.
$procs = Get-CimInstance Win32_Process -ErrorAction SilentlyContinue | Where-Object {
  $cmd = [string]$_.CommandLine
  ($_.Name -eq 'DeepSeek Harness.exe' -and $cmd -match 'desktop-host') -or
  ($_.Name -eq 'node.exe' -and $cmd -match '@deepseek-ai[\\/]+dsh[\\/]+lib[\\/]+bin\.js\s+web') -or
  ($_.Name -eq 'node.exe' -and $cmd -match '--profile\s+web')
}
$pids = @($procs | Select-Object -ExpandProperty ProcessId)
if ($pids.Count -eq 0) { exit 0 }

$ports = @()
try {
  $ports = Get-NetTCPConnection -State Listen -ErrorAction Stop |
    Where-Object { $pids -contains $_.OwningProcess } |
    Select-Object -ExpandProperty LocalPort
} catch {
  # Fallback for stripped-down PowerShell environments.
  foreach ($pidValue in $pids) {
    netstat -ano | Select-String ("LISTENING\s+" + $pidValue + "$") | ForEach-Object {
      $cols = ($_.ToString().Trim() -split '\s+')
      $ports += [int](($cols[1] -split ':')[-1])
    }
  }
}
$ports | Sort-Object -Unique
