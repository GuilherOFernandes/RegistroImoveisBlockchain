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

function Reset-Cluster {
    Write-Output 'Reinicialização explícita dos três nós: todos os dados e decisões em memória serão descartados.'
    Write-Output 'As instâncias web também reiniciam suas conexões e caches DNS para iniciar um cenário independente.'
    docker compose stop blockchain1 blockchain2 blockchain3 web1 web2
    Assert-Condition ($LASTEXITCODE -eq 0) 'Falha ao parar os nós e clientes web.'
    docker compose up -d --wait --wait-timeout 180
    Assert-Condition ($LASTEXITCODE -eq 0) 'Falha ao iniciar os seis serviços.'
    foreach ($index in 1..3) {
        $chain = @(Get-NodeChain $index)
        Assert-Condition ($chain.Count -eq 1 -and $chain[0].index -eq 0) 'O cenário deve iniciar somente com o gênese.'
    }
    $deadline = (Get-Date).AddSeconds(45)
    do {
        # Somente consultas são repetidas; nenhuma escrita é reenviada na preparação do cenário.
        $ready = $false
        try {
            $monitor = Invoke-Api '/api/nodes'
            $nodes = @($monitor.Body)
            $ready = $monitor.Status -eq 200 -and $nodes.Count -eq 3
            for ($index = 0; $index -lt $nodes.Count -and $ready; $index++) {
                $ready = $nodes[$index].disponivel -and $nodes[$index].nodeId -eq "BLOCKCHAIN-0$($index + 1)"
            }
        } catch [Net.WebException] { }
        if ($ready) { return }
        Start-Sleep -Seconds 2
    } while ((Get-Date) -lt $deadline)
    throw 'As conexões HTTP do cenário não ficaram prontas em 45 segundos.'
}

function Get-NodeChain([int]$Index) {
    $body = docker compose exec -T web1 wget -qO- "http://blockchain${Index}:8080/api/blockchain"
    Assert-Condition ($LASTEXITCODE -eq 0) "Falha ao consultar blockchain$Index."
    $parsed = ($body -join "`n") | ConvertFrom-Json
    foreach ($block in $parsed) { $block }
}

function Assert-ChainsEqual([int[]]$Nodes = @(1, 2, 3), [int]$ExpectedCount = 0) {
    $expected = $null
    foreach ($index in $Nodes) {
        $chain = @(Get-NodeChain $index)
        if ($ExpectedCount -gt 0) { Assert-Condition ($chain.Count -eq $ExpectedCount) 'Quantidade inesperada de blocos confirmados.' }
        $canonical = ConvertTo-Json -InputObject $chain -Depth 100 -Compress
        if ($null -eq $expected) { $expected = $canonical }
        Assert-Condition ($expected -ceq $canonical) 'As cadeias devem possuir índices, hashes e conteúdo idênticos.'
        Write-Output "APROVADO: blockchain$index, $($chain.Count) blocos, último hash $($chain[-1].hash)."
    }
}

function Register-Property([string]$Id) {
    $body = @{ imovelId = $Id; endereco = 'Rua São José, 100'; proprietario = 'Maria Silva' } | ConvertTo-Json -Compress
    $response = Invoke-Api '/api/properties' 'POST' $body
    Assert-Condition ($response.Status -eq 201) "O cadastro deveria obter maioria: $($response.Body | ConvertTo-Json -Compress)."
    Assert-Condition ($response.Body.bloco.index -gt 0 -and $response.Body.propostaId -eq $response.Body.bloco.hash) 'Resposta de confirmação inválida.'
    Assert-Condition ($response.Body.imovel.endereco -ceq 'Rua São José, 100') 'O endereço acentuado deve ser preservado em UTF-8.'
    Write-Output ('CADASTRO_CONFIRMADO=' + ($response.Body | ConvertTo-Json -Depth 20 -Compress))
}

function Transfer-Property([string]$Id, [string]$Owner = 'João Santos') {
    $body = @{ novoProprietario = $Owner } | ConvertTo-Json -Compress
    $response = Invoke-Api "/api/properties/$Id/transfer" 'POST' $body
    Assert-Condition ($response.Status -eq 200 -and $response.Body.imovel.proprietario -eq $Owner) "A transferência deveria ser confirmada: HTTP $($response.Status), $($response.Body | ConvertTo-Json -Depth 20 -Compress)."
    Write-Output ('TRANSFERENCIA_CONFIRMADA=' + ($response.Body | ConvertTo-Json -Depth 20 -Compress))
    $history = Invoke-Api "/api/properties/$Id/history"
    Assert-Condition ($history.Status -eq 200 -and @($history.Body).Count -eq 2) 'O histórico deve preservar cadastro e transferência.'
}

function Stop-Nodes([string[]]$Names) {
    docker compose stop @Names
    Assert-Condition ($LASTEXITCODE -eq 0) 'Não foi possível parar os nós.'
}

function Invoke-InternalProposal([string]$Id, [switch]$Resolve) {
    $arguments = @('compose', 'exec', '-T', 'web1', 'wget', '-qO-')
    $path = "http://blockchain1:8080/internal/proposals/$Id"
    if ($Resolve) { $arguments += '--post-data='; $path += '/resolve' }
    $raw = docker @arguments $path
    Assert-Condition ($LASTEXITCODE -eq 0) 'Falha ao consultar ou resolver a proposta interna.'
    return (($raw -join "`n") | ConvertFrom-Json)
}

docker compose config --quiet
Assert-Condition ($LASTEXITCODE -eq 0) 'Configuração Compose inválida.'
docker compose up -d --wait --wait-timeout 180
Assert-Condition ($LASTEXITCODE -eq 0) 'Os serviços não ficaram saudáveis.'

try {
    Reset-Cluster
    Register-Property 'IMV_MAIORIA-01'
    Transfer-Property 'IMV_MAIORIA-01'
    Assert-ChainsEqual -ExpectedCount 3
    foreach ($id in @('A/B', 'A\B', 'A B', 'A%B', 'A?B', 'A#B', 'ÁBC')) {
        $body = @{ imovelId = $id; endereco = 'Rua A'; proprietario = 'José' } | ConvertTo-Json -Compress
        $invalid = Invoke-Api '/api/properties' 'POST' $body
        Assert-Condition ($invalid.Status -eq 400 -and $invalid.Body.codigo -eq 'DADOS_INVALIDOS') 'Identificador incompatível deve ser rejeitado com erro padronizado.'
    }
    Assert-ChainsEqual -ExpectedCount 3
    & "$PSScriptRoot/Test-HttpCommunication.ps1" -BaseUrl $BaseUrl
    # O roteiro original verifica Round Robin, parada de web1, continuidade e restauração.
    & "$PSScriptRoot/Test-Infrastructure.ps1" -BaseUrl $BaseUrl

    # Pausar mantém o destino de rede, mas impede respostas: o timeout não prova ausência de preparo.
    $beforePause = ConvertTo-Json -InputObject @(Get-NodeChain 1) -Depth 100 -Compress
    try {
        docker compose pause blockchain2 blockchain3
        Assert-Condition ($LASTEXITCODE -eq 0) 'Falha ao pausar as réplicas do cenário de timeout.'
        $uncertain = Invoke-Api '/api/properties' 'POST' '{"imovelId":"TIMEOUT-PENDENTE","endereco":"Rua A","proprietario":"Maria"}'
        Assert-Condition ($uncertain.Status -eq 503 -and $uncertain.Body.codigo -eq 'CANCELAMENTO_PENDENTE') 'Réplicas sem resposta devem preservar o cancelamento incerto.'
        $pending = Invoke-InternalProposal $uncertain.Body.propostaId
        Assert-Condition ($pending.state -eq 'CANCELLED' -and $pending.resolutionRequired -and @($pending.votes).Count -eq 0) 'Estado incorreto após timeout de preparo.'
        $blocked = Invoke-Api '/api/properties' 'POST' '{"imovelId":"BLOQUEADO-PENDENTE","endereco":"Rua A","proprietario":"Maria"}'
        Assert-Condition ($blocked.Status -eq 503 -and $blocked.Body.codigo -eq 'OPERACAO_PENDENTE') 'Uma pendência incerta deve bloquear novas escritas.'
    } finally {
        docker compose unpause blockchain2 blockchain3
        Assert-Condition ($LASTEXITCODE -eq 0) 'Falha ao retomar as réplicas após o timeout.'
    }
    $resolved = Invoke-InternalProposal $uncertain.Body.propostaId -Resolve
    Assert-Condition ($resolved.state -eq 'CANCELLED' -and -not $resolved.resolutionRequired) 'A limpeza deve ser concluída após retomar as réplicas.'
    Assert-Condition ($beforePause -ceq (ConvertTo-Json -InputObject @(Get-NodeChain 1) -Depth 100 -Compress)) 'O timeout não pode alterar a cadeia confirmada.'
    Assert-ChainsEqual -ExpectedCount 3
    Write-Output 'APROVADO: timeout real, bloqueio por cancelamento pendente e resolução sem alterar as cadeias.'

    Stop-Nodes @('blockchain3')
    Register-Property 'IMV-MAIORIA-02'
    Transfer-Property 'IMV-MAIORIA-02' 'Ana Costa'
    Assert-ChainsEqual -Nodes @(1, 2) -ExpectedCount 5
    Stop-Nodes @('blockchain2')
    $pendingId = $null
    $before = ConvertTo-Json -InputObject @(Get-NodeChain 1) -Depth 100 -Compress
    foreach ($operation in @(
        @{ Path = '/api/properties'; Body = '{"imovelId":"BLOQUEADO","endereco":"Rua B","proprietario":"Maria"}' },
        @{ Path = '/api/properties/IMV_MAIORIA-01/transfer'; Body = '{"novoProprietario":"Sem Maioria"}' }
    )) {
        $response = Invoke-Api $operation.Path 'POST' $operation.Body
        Assert-Condition ($response.Status -eq 503) 'Coordenador sozinho não pode confirmar escrita.'
        Assert-Condition ($response.Body.codigo -in @('SEM_MAIORIA', 'CANCELAMENTO_PENDENTE', 'OPERACAO_PENDENTE')) 'Código inesperado no bloqueio sem maioria.'
        if ($response.Body.codigo -eq 'CANCELAMENTO_PENDENTE') { $pendingId = $response.Body.propostaId }
        Write-Output ('ESCRITA_BLOQUEADA=' + ($response.Body | ConvertTo-Json -Compress))
    }
    $after = ConvertTo-Json -InputObject @(Get-NodeChain 1) -Depth 100 -Compress
    Assert-Condition ($before -ceq $after) 'Escritas sem maioria não podem alterar a cadeia confirmada.'

    if ($pendingId) {
        $pending = Invoke-InternalProposal $pendingId
        Assert-Condition ($pending.state -eq 'CANCELLED' -and $pending.resolutionRequired -and @($pending.votes).Count -eq 0) 'O cancelamento pendente deve preservar a decisão e os destinos incertos.'
    } else {
        Write-Output 'Cancelamento pendente não observado: as falhas desta rodada foram classificadas como definitivas; o cenário incerto é coberto pelos testes automatizados.'
    }
    docker compose up -d --wait --wait-timeout 180
    Assert-Condition ($LASTEXITCODE -eq 0) 'Falha ao restaurar as réplicas isoladas.'
    if ($pendingId) {
        $resolved = Invoke-InternalProposal $pendingId -Resolve
        Assert-Condition ($resolved.state -eq 'CANCELLED' -and -not $resolved.resolutionRequired) 'A resolução deve concluir a limpeza remota.'
        Write-Output 'APROVADO: cancelamento pendente e resolução posterior.'
    }
    $stale = Invoke-Api '/api/properties' 'POST' '{"imovelId":"REPLICAS-ATRASADAS","endereco":"Rua B","proprietario":"Ana"}'
    Assert-Condition ($stale.Status -eq 503 -and $stale.Body.codigo -eq 'SEM_MAIORIA') 'Réplicas reiniciadas e desatualizadas não podem votar.'
    Assert-Condition ($before -ceq (ConvertTo-Json -InputObject @(Get-NodeChain 1) -Depth 100 -Compress)) 'Réplicas desatualizadas não podem alterar a cadeia do coordenador.'

    Reset-Cluster
    Register-Property 'IMV-LEITURA-01'
    Transfer-Property 'IMV-LEITURA-01'
    Assert-ChainsEqual -ExpectedCount 3
    Stop-Nodes @('blockchain1')
    $read = Invoke-Api '/api/blockchain'
    Assert-Condition ($read.Status -eq 200 -and $read.Node -eq 'BLOCKCHAIN-02') 'As consultas devem utilizar a primeira réplica sem coordenador.'
    $history = Invoke-Api '/api/properties/IMV-LEITURA-01/history'
    Assert-Condition ($history.Status -eq 200 -and @($history.Body).Count -eq 2) 'O histórico confirmado deve continuar acessível.'
    $before = ConvertTo-Json -InputObject @(Get-NodeChain 2) -Depth 100 -Compress
    $write = Invoke-Api '/api/properties' 'POST' '{"imovelId":"SEM-COORDENADOR","endereco":"Rua B","proprietario":"Ana"}'
    Assert-Condition ($write.Status -eq 503) 'Escritas sem coordenador devem permanecer bloqueadas.'
    Assert-Condition ($before -ceq (ConvertTo-Json -InputObject @(Get-NodeChain 2) -Depth 100 -Compress)) 'A réplica não pode receber a escrita externa.'
    Stop-Nodes @('blockchain2')
    $read = Invoke-Api '/api/blockchain'
    Assert-Condition ($read.Status -eq 200 -and $read.Node -eq 'BLOCKCHAIN-03') 'A última réplica deve continuar atendendo consultas.'
    Stop-Nodes @('blockchain3')
    foreach ($path in @('/api/properties', '/api/blockchain', '/api/blockchain/validate', '/api/properties/IMV-LEITURA-01/history')) {
        Assert-Condition ((Invoke-Api $path).Status -eq 503) 'Consultas sem nós devem retornar 503.'
    }
    $monitor = Invoke-Api '/api/nodes'
    Assert-Condition ($monitor.Status -eq 200 -and @($monitor.Body).Count -eq 3 -and @($monitor.Body | Where-Object { $_.disponivel }).Count -eq 0) 'O monitoramento deve continuar acessível.'
    foreach ($web in @('web1', 'web2')) {
        $health = docker compose exec -T $web wget -qO- http://127.0.0.1:8080/actuator/health
        Assert-Condition ($LASTEXITCODE -eq 0 -and ($health | ConvertFrom-Json).status -eq 'UP') 'As instâncias web devem permanecer saudáveis.'
    }
    Write-Output 'APROVADO: consulta alternativa, bloqueios sem coordenador e indisponibilidade total.'
} finally {
    # Sem persistência ou recuperação, a restauração segura do cenário reinicializa todos os nós juntos.
    Reset-Cluster
}
Register-Property 'IMV-EXEMPLO-FINAL'
Transfer-Property 'IMV-EXEMPLO-FINAL'
Assert-ChainsEqual -ExpectedCount 3
docker compose ps
Write-Output 'Todos os cenários de maioria passaram. Seis serviços saudáveis e três cadeias sincronizadas com gênese, cadastro e transferência finais.'
