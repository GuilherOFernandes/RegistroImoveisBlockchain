[CmdletBinding()]
param([string]$BaseUrl = 'http://localhost:8080')

$ErrorActionPreference = 'Stop'

function Assert-Condition($Condition, [string]$Message) {
    if (-not $Condition) { throw $Message }
}

function Invoke-Api([string]$Path, [string]$Method = 'GET', [string]$Body = '') {
    $request = [Net.HttpWebRequest]::Create("$BaseUrl$Path")
    $request.Method = $Method
    $request.Timeout = 75000
    $request.ReadWriteTimeout = 75000
    $request.AllowAutoRedirect = $false
    if ($Body) {
        $bytes = [Text.Encoding]::UTF8.GetBytes($Body)
        $request.ContentType = 'application/json; charset=utf-8'
        $request.ContentLength = $bytes.Length
        $stream = $request.GetRequestStream()
        try { $stream.Write($bytes, 0, $bytes.Length) } finally { $stream.Dispose() }
    }
    try { $response = $request.GetResponse() }
    catch [Net.WebException] {
        $response = $_.Exception.Response
        if (-not $response) { throw }
    }
    $reader = New-Object IO.StreamReader($response.GetResponseStream(), [Text.Encoding]::UTF8)
    try {
        $text = $reader.ReadToEnd()
        return @{ Status = [int]$response.StatusCode; Body = ($text | ConvertFrom-Json); Node = $response.Headers['X-Blockchain-Node'] }
    } finally { $reader.Dispose(); $response.Dispose() }
}

# Este roteiro acrescenta dados com identificadores únicos. Reinícios preservam os volumes e o histórico.
function Node-Json([int]$Index, [string]$Path) {
    $raw = docker compose exec -T web1 wget -qO- "http://blockchain${Index}:8080$Path"
    Assert-Condition ($LASTEXITCODE -eq 0) "Falha na consulta interna blockchain$Index$Path."
    return (($raw -join "`n") | ConvertFrom-Json)
}
function Get-NodeChain([int]$Index) { foreach ($block in (Node-Json $Index '/api/blockchain')) { $block } }
function Wait-Chains([int[]]$Nodes = @(1,2,3), [int]$ExpectedCount = 0) {
    $deadline = (Get-Date).AddSeconds(120)
    do {
        try {
            $expected = $null; $ok = $true
            foreach ($i in $Nodes) {
                $chain = @(Get-NodeChain $i)
                if ($ExpectedCount -gt 0 -and $chain.Count -ne $ExpectedCount) { $ok = $false }
                $json = ConvertTo-Json -InputObject $chain -Depth 100 -Compress
                if ($null -eq $expected) { $expected = $json }
                if ($expected -cne $json -or -not (Node-Json $i '/api/blockchain/validate').valid) { $ok = $false }
            }
            $snapshot = Node-Json 1 '/internal/recovery'
            if (@($snapshot.proposals | Where-Object { $_.state -in @('PREPARED','COMMIT_DECIDED') -or $_.resolutionRequired }).Count) { $ok = $false }
            if ($ok) { Write-Output "APROVADO: cadeias $($Nodes -join ',') iguais e válidas, $($chain.Count) blocos."; return }
        } catch { }
        Start-Sleep -Seconds 2
    } while ((Get-Date) -lt $deadline)
    throw 'As cadeias não convergiram com decisões resolvidas em 120 segundos.'
}
function Start-All {
    docker compose up -d
    Assert-Condition ($LASTEXITCODE -eq 0) 'Os seis serviços não ficaram saudáveis.'
    $deadline = (Get-Date).AddSeconds(180)
    do {
        $ids = @(docker compose ps -q)
        $health = @(docker inspect --format '{{.State.Health.Status}}' @ids)
        if ($health.Count -eq 6 -and @($health | Where-Object { $_ -ne 'healthy' }).Count -eq 0) { break }
        Start-Sleep -Seconds 2
    } while ((Get-Date) -lt $deadline)
    Assert-Condition ($health.Count -eq 6 -and @($health | Where-Object { $_ -ne 'healthy' }).Count -eq 0) 'Os health checks não ficaram saudáveis.'
    Wait-Chains
}
function Register-Property([string]$Id) {
    $body = @{ imovelId=$Id; endereco='Rua São José, 100'; proprietario='José Silva' } | ConvertTo-Json -Compress
    $r = Invoke-Api '/api/properties' 'POST' $body
    Assert-Condition ($r.Status -eq 201 -and $r.Body.propostaId -eq $r.Body.bloco.hash -and $r.Body.imovel.endereco -ceq 'Rua São José, 100') "Cadastro sem confirmação durável válida: $($r.Body | ConvertTo-Json -Compress)."
    Write-Output "APROVADO: cadastro $Id, bloco $($r.Body.bloco.index)."
}
function Transfer-Property([string]$Id) {
    $r = Invoke-Api "/api/properties/$Id/transfer" 'POST' '{"novoProprietario":"João Santos"}'
    Assert-Condition ($r.Status -eq 200 -and $r.Body.imovel.proprietario -ceq 'João Santos') "Transferência inválida: HTTP $($r.Status), $($r.Body | ConvertTo-Json -Compress)."
    $history = Invoke-Api "/api/properties/$Id/history"
    Assert-Condition ($history.Status -eq 200 -and @($history.Body).Count -eq 2) 'Histórico incompleto.'
    Write-Output "APROVADO: transferência e histórico de $Id."
}
function Stop-Nodes([string[]]$Names) { docker compose stop @Names; Assert-Condition ($LASTEXITCODE -eq 0) 'Falha ao parar os nós.' }
function Resolve-Proposal([string]$Id) {
    $raw = docker compose exec -T web1 wget -qO- --post-data= "http://blockchain1:8080/internal/proposals/$Id/resolve"
    Assert-Condition ($LASTEXITCODE -eq 0) 'A resolução interna falhou.'
    return (($raw -join "`n") | ConvertFrom-Json)
}

docker compose config --quiet
Assert-Condition ($LASTEXITCODE -eq 0) 'Configuração Compose inválida.'
$prefix = 'CHECK-' + [Guid]::NewGuid().ToString('N').Substring(0,10)
Start-All
$initialCount = @(Get-NodeChain 1).Count
try {
    Register-Property "${prefix}_01"; Transfer-Property "${prefix}_01"
    Wait-Chains -ExpectedCount ($initialCount+2)
    foreach ($id in @('A/B','A\B','A B','A%B','A?B','A#B','ÁBC')) {
        $r = Invoke-Api '/api/properties' 'POST' (@{imovelId=$id;endereco='Rua A';proprietario='José'} | ConvertTo-Json -Compress)
        Assert-Condition ($r.Status -eq 400 -and $r.Body.codigo -eq 'DADOS_INVALIDOS') 'Identificador incompatível deve retornar 400.'
    }
    & "$PSScriptRoot/Test-HttpCommunication.ps1" -BaseUrl $BaseUrl
    & "$PSScriptRoot/Test-Infrastructure.ps1" -BaseUrl $BaseUrl
    $before = ConvertTo-Json -InputObject @(Get-NodeChain 1) -Depth 100 -Compress
    try {
        docker compose pause blockchain2 blockchain3
        Assert-Condition ($LASTEXITCODE -eq 0) 'Falha ao pausar réplicas.'
        $r = Invoke-Api '/api/properties' 'POST' (@{imovelId="${prefix}-TIMEOUT";endereco='Rua A';proprietario='Maria'} | ConvertTo-Json -Compress)
        Assert-Condition ($r.Status -eq 503 -and $r.Body.codigo -eq 'CANCELAMENTO_PENDENTE') 'Timeout deve preservar cancelamento incerto.'
        $proposalId = $r.Body.propostaId
        $pending = Node-Json 1 "/internal/proposals/$proposalId"
        Assert-Condition ($pending.state -eq 'CANCELLED' -and $pending.resolutionRequired) 'Cancelamento incerto não preservado.'
        $blocked = Invoke-Api '/api/properties' 'POST' (@{imovelId="${prefix}-BLOCKED";endereco='Rua A';proprietario='Maria'} | ConvertTo-Json -Compress)
        Assert-Condition ($blocked.Status -eq 503 -and $blocked.Body.codigo -eq 'OPERACAO_PENDENTE') 'Pendência deve bloquear novas escritas.'
    } finally {
        docker compose unpause blockchain2 blockchain3
        Assert-Condition ($LASTEXITCODE -eq 0) 'Falha ao retomar réplicas.'
    }
    $resolved = Resolve-Proposal $proposalId
    Assert-Condition ($resolved.state -eq 'CANCELLED' -and -not $resolved.resolutionRequired) 'Cancelamento não resolvido.'
    Assert-Condition ($before -ceq (ConvertTo-Json -InputObject @(Get-NodeChain 1) -Depth 100 -Compress)) 'Timeout alterou a cadeia confirmada.'
    Write-Output 'APROVADO: timeout real, bloqueio e resolução durável.'
    Stop-Nodes @('blockchain3')
    Register-Property "${prefix}-02"; Transfer-Property "${prefix}-02"
    Wait-Chains -Nodes @(1,2) -ExpectedCount ($initialCount+4)
    Stop-Nodes @('blockchain2')
    $before = ConvertTo-Json -InputObject @(Get-NodeChain 1) -Depth 100 -Compress
    $r = Invoke-Api '/api/properties' 'POST' (@{imovelId="${prefix}-NOQUORUM";endereco='Rua A';proprietario='Maria'} | ConvertTo-Json -Compress)
    Assert-Condition ($r.Status -eq 503) 'Coordenador sozinho não pode confirmar escrita.'
    Assert-Condition ($before -ceq (ConvertTo-Json -InputObject @(Get-NodeChain 1) -Depth 100 -Compress)) 'Escrita sem maioria alterou a cadeia.'
    Start-All
    Wait-Chains -ExpectedCount ($initialCount+4)
    Write-Output 'APROVADO: reintegração automática das réplicas sem reiniciar os clientes web.'
    Stop-Nodes @('blockchain1')
    $read = Invoke-Api "/api/properties/${prefix}_01/history"
    Assert-Condition ($read.Status -eq 200 -and $read.Node -eq 'BLOCKCHAIN-02' -and @($read.Body).Count -eq 2) 'Consulta alternativa falhou.'
    $r = Invoke-Api '/api/properties' 'POST' (@{imovelId="${prefix}-NOCOORD";endereco='Rua A';proprietario='Maria'} | ConvertTo-Json -Compress)
    Assert-Condition ($r.Status -eq 503) 'Escritas sem coordenador devem ser bloqueadas.'
    Stop-Nodes @('blockchain2')
    $read = Invoke-Api '/api/blockchain'
    Assert-Condition ($read.Status -eq 200 -and $read.Node -eq 'BLOCKCHAIN-03') 'A última réplica deve atender consultas.'
    Stop-Nodes @('blockchain3')
    foreach ($path in @('/api/properties','/api/blockchain','/api/blockchain/validate',"/api/properties/${prefix}_01/history")) {
        Assert-Condition ((Invoke-Api $path).Status -eq 503) 'Sem nós, consultas devem retornar 503.'
    }
    $monitor = Invoke-Api '/api/nodes'
    Assert-Condition ($monitor.Status -eq 200 -and @($monitor.Body | Where-Object {$_.disponivel}).Count -eq 0) 'Monitoramento indisponível.'
    foreach ($web in @('web1','web2')) {
        $health = docker compose exec -T $web wget -qO- http://127.0.0.1:8080/actuator/health
        Assert-Condition ($LASTEXITCODE -eq 0 -and ($health | ConvertFrom-Json).status -eq 'UP') 'Saúde web depende dos nós.'
    }
    Write-Output 'APROVADO: ausência do coordenador, indisponibilidade total e independência web.'
} finally { Start-All }
Register-Property "${prefix}-FINAL"; Transfer-Property "${prefix}-FINAL"
Wait-Chains -ExpectedCount ($initialCount+6)
docker compose ps
Write-Output 'Todos os cenários de maioria passaram; o histórico anterior foi preservado e nenhum volume foi excluído.'
