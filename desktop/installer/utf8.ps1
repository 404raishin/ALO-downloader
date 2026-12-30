# Lets ALO.exe start from any folder: jpackage's launcher hands the paths to Java in the old code page
# of the PC, so without this a Windows user called 陈 on an English Windows could not start ALO.
param([string]$Exe)
$ErrorActionPreference = 'Stop'
Add-Type -Namespace Alo -Name Resources -MemberDefinition @'
[DllImport("kernel32", CharSet = CharSet.Unicode, SetLastError = true)] public static extern IntPtr LoadLibraryExW(string file, IntPtr none, uint flags);
[DllImport("kernel32", SetLastError = true)] public static extern IntPtr FindResourceW(IntPtr module, IntPtr name, IntPtr type);
[DllImport("kernel32", SetLastError = true)] public static extern IntPtr LoadResource(IntPtr module, IntPtr found);
[DllImport("kernel32")] public static extern IntPtr LockResource(IntPtr loaded);
[DllImport("kernel32")] public static extern int SizeofResource(IntPtr module, IntPtr found);
[DllImport("kernel32")] public static extern bool FreeLibrary(IntPtr module);
[DllImport("kernel32", CharSet = CharSet.Unicode, SetLastError = true)] public static extern IntPtr BeginUpdateResourceW(string file, bool clear);
[DllImport("kernel32", SetLastError = true)] public static extern bool UpdateResourceW(IntPtr update, IntPtr type, IntPtr name, ushort language, byte[] data, int size);
[DllImport("kernel32", SetLastError = true)] public static extern bool EndUpdateResourceW(IntPtr update, bool discard);
'@
$manifestType = [IntPtr]24
$first = [IntPtr]1
$english = 1033

$module = [Alo.Resources]::LoadLibraryExW($Exe, [IntPtr]::Zero, 2)
$found = [Alo.Resources]::FindResourceW($module, $first, $manifestType)
if ($found -eq [IntPtr]::Zero) { throw "$Exe has no manifest" }
$bytes = New-Object byte[] ([Alo.Resources]::SizeofResource($module, $found))
[Runtime.InteropServices.Marshal]::Copy([Alo.Resources]::LockResource([Alo.Resources]::LoadResource($module, $found)), $bytes, 0, $bytes.Length)
[void][Alo.Resources]::FreeLibrary($module)

$manifest = [Text.Encoding]::UTF8.GetString($bytes)
if ($manifest -notmatch 'activeCodePage') {
    $end = [regex]'</(\w+:)?windowsSettings>'
    if (-not $end.IsMatch($manifest)) { throw "unexpected manifest:`n$manifest" }
    $setting = '<activeCodePage xmlns="http://schemas.microsoft.com/SMI/2019/WindowsSettings">UTF-8</activeCodePage>'
    $bytes = [Text.Encoding]::UTF8.GetBytes($end.Replace($manifest, { param($m) $setting + $m.Value }, 1))
    Set-ItemProperty $Exe IsReadOnly $false
    $update = [Alo.Resources]::BeginUpdateResourceW($Exe, $false)
    $ok = [Alo.Resources]::UpdateResourceW($update, $manifestType, $first, $english, $bytes, $bytes.Length)
    if (-not ([Alo.Resources]::EndUpdateResourceW($update, -not $ok) -and $ok)) { throw "cannot change $Exe" }
}
