[CmdletBinding()]
param([string]$ProjectName = ('registro-test-' + [Guid]::NewGuid().ToString('N').Substring(0,10)), [int]$Port = 18080, [switch]$SkipBuild, [switch]$KeepEnvironment)
$ErrorActionPreference = 'Stop'
if ($ProjectName -notmatch '^registro-test-[a-z0-9-]+$') { throw 'Use um projeto isolado com prefixo registro-test-.' }
$root = Split-Path $PSScriptRoot -Parent
Set-Location $root
$artifacts = Join-Path $root "blockchain-node/target/$ProjectName"
[IO.Directory]::CreateDirectory($artifacts) | Out-Null
$manifest = Join-Path $artifacts 'compose.json'
$baseUrl = "http://127.0.0.1:$Port"
$oldProject = $env:COMPOSE_PROJECT_NAME; $oldFile = $env:COMPOSE_FILE
$holder = "$ProjectName-ip-holder"
function Assert($Condition, [string]$Message) { if (-not $Condition) { throw $Message } }
function Compose { docker compose -p $ProjectName -f $manifest @args; if ($LASTEXITCODE -ne 0) { throw "Falha no Compose isolado: $args" } }
function Api([string]$Path, [string]$Method = 'GET', [string]$Body = '') {
    $request = [Net.HttpWebRequest]::Create("$baseUrl$Path"); $request.Method=$Method; $request.Timeout=75000; $request.AllowAutoRedirect=$false
    if ($Body) {
        $bytes=[Text.Encoding]::UTF8.GetBytes($Body); $request.ContentType='application/json; charset=utf-8'; $request.ContentLength=$bytes.Length
        $stream=$request.GetRequestStream(); try {$stream.Write($bytes,0,$bytes.Length)} finally {$stream.Dispose()}
    }
    try {$response=$request.GetResponse()} catch [Net.WebException] {$response=$_.Exception.Response; if(-not $response){throw}}
    $reader=New-Object IO.StreamReader($response.GetResponseStream(),[Text.Encoding]::UTF8)
    try { $text=$reader.ReadToEnd(); try {$data=$text|ConvertFrom-Json} catch {$data=$text}; return @{Status=[int]$response.StatusCode;Body=$data;Node=$response.Headers['X-Blockchain-Node']} }
    finally {$reader.Dispose();$response.Dispose()}
}
function Internal([int]$Node, [string]$Path) {
    $raw=Compose exec -T web1 wget -qO- "http://blockchain${Node}:8080$Path"
    return (($raw -join "`n")|ConvertFrom-Json)
}
function Chain([int]$Node) { foreach($block in (Internal $Node '/api/blockchain')){$block} }
function Canonical($Value) { return (ConvertTo-Json -InputObject $Value -Depth 100 -Compress) }
function Wait-Equal([int]$Count=0) {
    $deadline=(Get-Date).AddSeconds(150)
    do {
        try {
            $expected=$null; $ok=$true
            foreach($i in 1..3) {
                $chain=@(Chain $i); $json=Canonical $chain
                if($null -eq $expected){$expected=$json}
                if($json -cne $expected -or ($Count -gt 0 -and $chain.Count -ne $Count) -or -not (Internal $i '/api/blockchain/validate').valid){$ok=$false}
            }
            $snapshot=Internal 1 '/internal/recovery'
            if(@($snapshot.proposals|Where-Object {$_.state -in @('PREPARED','COMMIT_DECIDED') -or $_.resolutionRequired}).Count){$ok=$false}
            $public=Api '/api/properties'
            if($ok -and $public.Status -eq 200){return}
        } catch { }
        Start-Sleep -Seconds 2
    } while((Get-Date) -lt $deadline)
    throw 'Cadeias válidas não convergiram com decisões resolvidas.'
}
function Wait-Healthy {
    $deadline=(Get-Date).AddSeconds(120)
    do {
        $ids=@(Compose ps -q); $states=@(docker inspect --format '{{.State.Health.Status}}' @ids)
        if($states.Count -eq 6 -and @($states|Where-Object {$_ -ne 'healthy'}).Count -eq 0){return}
        Start-Sleep -Seconds 2
    } while((Get-Date) -lt $deadline)
    throw 'Os health checks não retornaram ao estado saudável.'
}
function Write-Property([string]$Id) {
    $r=Api '/api/properties' 'POST' (Canonical @{imovelId=$Id;endereco='Avenida São João';proprietario='José Silva'})
    Assert ($r.Status -eq 201) "Cadastro falhou: $(Canonical $r.Body)"
}
function Transfer([string]$Id,[string]$Owner) {
    $r=Api "/api/properties/$Id/transfer" 'POST' (Canonical @{novoProprietario=$Owner})
    Assert ($r.Status -eq 200 -and $r.Body.imovel.proprietario -ceq $Owner) "Transferência falhou: $(Canonical $r.Body)"
}
try {
    # Deriva a arquitetura de seis serviços, trocando todos os nomes de rede, imagens, porta e volumes.
    Remove-Item Env:COMPOSE_PROJECT_NAME -ErrorAction SilentlyContinue
    Remove-Item Env:COMPOSE_FILE -ErrorAction SilentlyContinue
    $raw=docker compose config --format json; Assert ($LASTEXITCODE -eq 0) 'Compose original inválido.'
    $config=($raw -join "`n")|ConvertFrom-Json; $config.name=$ProjectName
    Assert (@($config.services.PSObject.Properties).Count -eq 6) 'A arquitetura deve conter seis serviços.'
    foreach($entry in $config.networks.PSObject.Properties){$entry.Value.name="$($ProjectName)_$($entry.Name)"}
    foreach($entry in $config.volumes.PSObject.Properties){$entry.Value.name="$($ProjectName)_$($entry.Name)"}
    foreach($entry in $config.services.PSObject.Properties){
        $entry.Value.PSObject.Properties.Remove('build')
        if($entry.Name -like 'blockchain*'){
            $entry.Value.image='registro-persist-node:final'
            $entry.Value.environment | Add-Member -NotePropertyName RECOVERY_INTERVAL_MS -NotePropertyValue '1000' -Force
            $entry.Value.environment | Add-Member -NotePropertyName RECOVERY_INITIAL_DELAY_MS -NotePropertyValue '1000' -Force
        }
        if($entry.Name -like 'web*'){$entry.Value.image='registro-persist-web:review'}
    }
    $config.services.haproxy.ports=@(@{target=8080;published="$Port";host_ip='127.0.0.1';protocol='tcp'})
    [IO.File]::WriteAllText($manifest,(Canonical $config),(New-Object Text.UTF8Encoding($false)))
    if(-not $SkipBuild){
        docker build -t registro-persist-node:final ./blockchain-node; Assert ($LASTEXITCODE -eq 0) 'Build e testes do nó falharam.'
        docker build -t registro-persist-web:review ./web-app; Assert ($LASTEXITCODE -eq 0) 'Build e testes web falharam.'
    }
    $env:COMPOSE_PROJECT_NAME=$ProjectName; $env:COMPOSE_FILE=$manifest
    Write-Output "Projeto isolado: $ProjectName. Os três volumes de teste serão preservados, inclusive evidências de adulteração."
    Compose up -d --wait --wait-timeout 180
    Wait-Equal
    $webBefore=@(Compose ps -q web1 web2)
    $id='PERSIST-'+[Guid]::NewGuid().ToString('N').Substring(0,8)
    Write-Property $id; Transfer $id 'João Santos'
    Compose stop blockchain3
    Transfer $id 'Ana Costa'; Write-Property "$id-OUTRO"
    Compose start blockchain3
    Wait-Equal
    Compose stop blockchain2
    Transfer $id 'Marília'
    Compose start blockchain2
    Wait-Equal
    Write-Output 'T07 APROVADO: réplica recuperou operações e forneceu o único voto remoto disponível.'

    $before=@(Chain 1); $historyBefore=Canonical (Api "/api/properties/$id/history").Body
    Compose restart blockchain1 blockchain2 blockchain3
    Compose up -d --wait --wait-timeout 180
    Wait-Equal -Count $before.Count
    Assert ((Canonical @(Chain 1)) -ceq (Canonical $before)) 'T09: reinício alterou cadeia, hashes ou timestamps.'
    Assert ((Canonical (Api "/api/properties/$id/history").Body) -ceq $historyBefore) 'T09: histórico não preservado.'
    Compose up -d --force-recreate --no-deps --wait --wait-timeout 180 blockchain1 blockchain2 blockchain3
    Wait-Equal -Count $before.Count
    Assert ((Canonical @(Chain 1)) -ceq (Canonical $before)) 'T09: recriação com volumes alterou os blocos.'
    Assert ((Api '/api/properties').Body | Where-Object {$_.imovelId -eq $id -and $_.proprietario -ceq 'Marília'}) 'Proprietário não preservado.'
    Write-Output 'T09 APROVADO: reinício simultâneo e recriação preservaram cadeia integral, histórico, hashes e timestamps.'

    $nodeId=(Compose ps -q blockchain3).Trim()
    $oldIp=(docker inspect --format '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' $nodeId).Trim()
    Compose rm -s -f blockchain3
    docker run -d --name $holder --network "$($ProjectName)_internal" --memory=32m --entrypoint sh registro-persist-node:final -c 'sleep 600'
    Assert ($LASTEXITCODE -eq 0) 'Falha ao reservar endereço temporário no teste DNS.'
    Compose up -d --no-deps --wait --wait-timeout 180 blockchain3
    $newNodeId=(Compose ps -q blockchain3).Trim()
    $newIp=(docker inspect --format '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' $newNodeId).Trim()
    Assert ($oldIp -ne $newIp) 'O cenário DNS precisa efetivamente mudar o IP.'
    Wait-Equal
    Write-Property "$id-DNS"
    Wait-Equal
    Assert ((@($webBefore) -join ',') -ceq (@(Compose ps -q web1 web2) -join ',')) 'Clientes web foram recriados durante o teste DNS.'
    docker rm -f $holder | Out-Null
    Write-Output "DNS APROVADO: $oldIp -> $newIp, sem reiniciar os clientes web e sem repetir escritas."

    # Adultera somente o arquivo da réplica isolada, mantendo os hashes originais como evidência.
    Compose stop blockchain3
    $original=Join-Path $artifacts 'state-before-tamper.json'; $tampered=Join-Path $artifacts 'state-tampered.json'
    Compose cp 'blockchain3:/app/data/state.json' $original
    $json=Get-Content -Raw -Encoding utf8 $original|ConvertFrom-Json
    $json.chain[1].data.proprietario='ADULTERADO'
    [IO.File]::WriteAllText($tampered,(Canonical $json),(New-Object Text.UTF8Encoding($false)))
    Compose cp $tampered 'blockchain3:/app/data/state.json'
    $config.services.blockchain3.environment.RECOVERY_INITIAL_DELAY_MS='15000'
    [IO.File]::WriteAllText($manifest,(Canonical $config),(New-Object Text.UTF8Encoding($false)))
    Compose up -d --no-deps --force-recreate blockchain3
    $deadline=(Get-Date).AddSeconds(60); $detected=$false
    do {
        try {$status=Internal 3 '/internal/status'; if($status.state -eq 'INTEGRIDADE_COMPROMETIDA'){$detected=$true;break}} catch {}
        Start-Sleep -Seconds 1
    } while((Get-Date) -lt $deadline)
    Assert $detected 'T08: adulteração não foi observada antes da recuperação.'
    Assert (-not (Internal 3 '/internal/recovery').valid) 'T08: dados adulterados foram disponibilizados como válidos.'
    $logs=Compose logs --no-color blockchain3
    [IO.File]::WriteAllText((Join-Path $artifacts 'tamper-detection.log'),($logs -join "`n"),(New-Object Text.UTF8Encoding($false)))
    Wait-Equal
    $evidence=Compose exec -T blockchain3 sh -c 'ls /app/data/state.corrupt.*.json'
    Assert ($evidence -match 'state.corrupt.') 'T08: evidência não foi preservada no volume.'
    Write-Output "T08 APROVADO: corrupção detectada, consultas bloqueadas e cadeia recuperada; evidências em $artifacts e no volume isolado."

    # Reinicia o coordenador com cancelamento ainda incerto; os destinos precisam sobreviver no JSON.
    $beforePending=Canonical @(Chain 1)
    try {
        Compose pause blockchain2 blockchain3
        $r=Api '/api/properties' 'POST' (Canonical @{imovelId="$id-PENDING";endereco='Rua A';proprietario='Maria'})
        Assert ($r.Status -eq 503 -and $r.Body.codigo -eq 'CANCELAMENTO_PENDENTE') 'Pendência não reproduzida.'
        $proposalId=$r.Body.propostaId
        Compose restart blockchain1
        $deadline=(Get-Date).AddSeconds(90); $pending=$null
        do {try {$pending=Internal 1 "/internal/proposals/$proposalId";break} catch {}; Start-Sleep -Seconds 2} while((Get-Date) -lt $deadline)
        Assert ($pending.state -eq 'CANCELLED' -and $pending.resolutionRequired) 'Reinício perdeu o cancelamento pendente.'
    } finally {Compose unpause blockchain2 blockchain3}
    Wait-Equal
    Wait-Healthy
    Compose up -d --wait --wait-timeout 180
    Wait-Equal
    Assert ($beforePending -ceq (Canonical @(Chain 1))) 'A resolução após reinício alterou a cadeia.'
    Write-Output 'APROVADO: cancelamento pendente sobreviveu ao reinício e foi resolvido automaticamente.'

    & "$PSScriptRoot/Test-MajorityConfirmation.ps1" -BaseUrl $baseUrl
    Assert ($LASTEXITCODE -eq 0) 'Os roteiros anteriores falharam.'
    Write-Output 'APROVADO: T07, T08, T09, DNS, propostas pendentes e os três roteiros anteriores.'
    Compose ps
} finally {
    # Apenas contêineres e redes deste projeto. Nenhum volume é excluído.
    $remaining=@(docker ps -aq --filter "name=$holder")
    if($remaining.Count){docker rm -f @remaining | Out-Null}
    if((Test-Path -LiteralPath $manifest) -and -not $KeepEnvironment){docker compose -p $ProjectName -f $manifest down}
    $env:COMPOSE_PROJECT_NAME=$oldProject; $env:COMPOSE_FILE=$oldFile
}
