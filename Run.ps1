param(
  [string]$Image = '',
  [string[]]$Override = @(),
  [string]$Fiji = 'D:\Program Files (x86)\fiji-stable-win64-jdk\Fiji.app',
  [ValidateSet('png_mask','roi_mask')][string]$Mode = 'png_mask'
)
$ErrorActionPreference='Stop'
# Use the same ImageJ and Groovy libraries as the selected Fiji installation.
$jars=Join-Path $Fiji 'jars'
$ij=Get-ChildItem -LiteralPath $jars -Filter 'ij-1*.jar' | Select-Object -First 1
$groovy=Get-ChildItem -LiteralPath $jars -Filter 'groovy-*.jar' | Where-Object Name -Match '^groovy-\d' | Select-Object -First 1
if(!$ij -or !$groovy){throw 'Specify -Fiji with the path of Fiji.app'}
if(!$Image -and $Override.Count){throw 'Use settings.properties for batch overrides'}
# Batch.groovy expects the project root, optional --roi_mask, image stem and overrides.
$opts=@()
if($Image){$opts=@($Image)+$Override}
if($Mode -eq 'roi_mask'){$opts=@('--roi_mask')+$opts}
# Pass each override separately so paths containing spaces stay intact.
& java '-Djava.awt.headless=true' -Xmx1500m -cp "$($ij.FullName);$($groovy.FullName)" groovy.ui.GroovyMain (Join-Path $PSScriptRoot 'Batch.groovy') $PSScriptRoot @opts
if ($LASTEXITCODE){throw 'Analysis failed. Check run.log in the new output directory.'}
