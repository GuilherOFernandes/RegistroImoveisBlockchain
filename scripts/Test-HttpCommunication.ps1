[CmdletBinding()]
param([string]$BaseUrl = 'http://localhost:8080')

$ErrorActionPreference = 'Stop'

function Assert-Condition($Condition, [string]$Message) {
    if (-not $Condition) { throw $Message }
}

function Invoke-Api([string]$Path, [string]$Method = 'GET', [string]$Body = '') {
    $options = @{ Uri = "$BaseUrl$Path"; Method = $Method; UseBasicParsing = $true; TimeoutSec = 30 }
    if ($Body) { $options.Body = [Text.Encoding]::UTF8.GetBytes($Body); $options.ContentType = 'application/json; charset=utf-8' }
    try {
        $response = Invoke-WebRequest @options
        return @{ Status = [int]$response.StatusCode; Body = ($response.Content | ConvertFrom-Json); Headers = $response.Headers }
    } catch {
        if (-not $_.Exception.Response) { throw }
        $response = $_.Exception.Response
        $bodyText = $_.ErrorDetails.Message
        if (-not $bodyText) {
            $reader = New-Object IO.StreamReader($response.GetResponseStream())
            try { $bodyText = $reader.ReadToEnd() } finally { $reader.Dispose() }
        }
        return @{ Status = [int]$response.StatusCode; Body = ($bodyText | ConvertFrom-Json); Headers = $response.Headers }
    }
}

function Assert-Read([string]$ExpectedNode) {
    $response = Invoke-Api '/api/blockchain'
    Assert-Condition ($response.Status -eq 200) 'A consulta da cadeia falhou.'
    Assert-Condition ($response.Headers['X-Blockchain-Node'] -eq $ExpectedNode) 'A consulta utilizou um nó diferente do esperado.'
    $chain = @($response.Body)
    Assert-Condition ($chain.Count -eq 1 -and $chain[0].index -eq 0) 'A cadeia de produção deve conter somente o gênese.'
    $validation = Invoke-Api '/api/blockchain/validate'
    Assert-Condition ($validation.Status -eq 200 -and $validation.Body.valid) 'A validação da cadeia falhou.'
    $properties = Invoke-Api '/api/properties'
    Assert-Condition ($properties.Status -eq 200 -and ($null -eq $properties.Body -or @($properties.Body).Count -eq 0)) 'A listagem inicial deve estar vazia.'
    Write-Output "APROVADO: consultas pelo nó $ExpectedNode, somente gênese e blockchain válida."
}

function Assert-Monitor([int]$Available) {
    $response = Invoke-Api '/api/nodes'
    $nodes = @($response.Body)
    Assert-Condition ($response.Status -eq 200 -and $nodes.Count -eq 3) 'O monitoramento deve apresentar os três nós.'
    Assert-Condition (@($nodes | Where-Object { $_.disponivel }).Count -eq $Available) 'Quantidade inesperada de nós disponíveis.'
    Write-Output "APROVADO: monitoramento acessível, $Available de 3 nós disponíveis."
}

function Assert-WritesBlocked {
    $registration = Invoke-Api '/api/properties' 'POST' '{"imovelId":"IMV001","endereco":"Rua A, 100","proprietario":"Maria Silva"}'
    Assert-Condition ($registration.Status -eq 503) 'O cadastro não pode ser confirmado sem maioria.'
    $transfer = Invoke-Api '/api/properties/IMV001/transfer' 'POST' '{"novoProprietario":"João Santos"}'
    # Com coordenador disponível, a pré-validação identifica a ausência do imóvel; nenhuma escrita é realizada.
    Assert-Condition ($transfer.Status -in @(404, 503)) 'A transferência não pode ser confirmada.'
    Write-Output "APROVADO: escritas bloqueadas (cadastro $($registration.Status), transferência $($transfer.Status))."
}

function Stop-Node([string[]]$Names) {
    docker compose stop @Names
    Assert-Condition ($LASTEXITCODE -eq 0) 'Falha ao parar os nós solicitados.'
}

docker compose config --quiet
Assert-Condition ($LASTEXITCODE -eq 0) 'Compose inválido.'
docker compose up -d --wait --wait-timeout 180
Assert-Condition ($LASTEXITCODE -eq 0) 'Os serviços não ficaram saudáveis.'

try {
    Assert-Monitor 3
    Assert-Read 'BLOCKCHAIN-01'
    Assert-WritesBlocked
    Stop-Node @('blockchain1')
    Assert-Monitor 2
    Assert-Read 'BLOCKCHAIN-02'
    Assert-WritesBlocked
    Stop-Node @('blockchain2')
    Assert-Monitor 1
    Assert-Read 'BLOCKCHAIN-03'
    Stop-Node @('blockchain3')
    Assert-Monitor 0
    foreach ($path in @('/api/properties', '/api/blockchain', '/api/blockchain/validate', '/api/properties/IMV001/history')) {
        $response = Invoke-Api $path
        Assert-Condition ($response.Status -eq 503) "O endpoint $path deve informar indisponibilidade."
    }
    Assert-WritesBlocked
    foreach ($web in @('web1', 'web2')) {
        $body = docker compose exec -T $web wget -qO- http://127.0.0.1:8080/actuator/health
        Assert-Condition ($LASTEXITCODE -eq 0 -and ($body | ConvertFrom-Json).status -eq 'UP') "A saúde de $web deve ser independente dos nós."
    }
    Assert-Condition ((Invoke-Api '/actuator/health').Status -eq 200) 'O HAProxy deve continuar acessível.'
    Write-Output 'APROVADO: indisponibilidade total tratada e instâncias web saudáveis.'
} finally {
    docker compose up -d --wait --wait-timeout 180
    Assert-Condition ($LASTEXITCODE -eq 0) 'Falha ao restaurar os seis serviços.'
}
Assert-Monitor 3
Assert-Read 'BLOCKCHAIN-01'
docker compose ps
Write-Output 'Todos os cenários HTTP foram aprovados; os seis serviços estão saudáveis.'
