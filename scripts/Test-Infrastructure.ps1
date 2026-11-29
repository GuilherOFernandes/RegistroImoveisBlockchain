# Execute na raiz do projeto, após docker compose up -d --wait.
[CmdletBinding()]
param([string]$BaseUrl = 'http://localhost:8080')

$ErrorActionPreference = 'Stop'

function Assert-Condition($Condition, [string]$Message) {
    if (-not $Condition) { throw $Message }
}

function Wait-ServiceHealthy([string]$Service) {
    $deadline = (Get-Date).AddSeconds(120)
    do {
        $containerId = docker compose ps -q $Service
        if ($LASTEXITCODE -eq 0 -and $containerId) {
            $health = docker inspect --format '{{.State.Health.Status}}' $containerId
            if ($LASTEXITCODE -eq 0 -and $health -eq 'healthy') { return }
        }
        Start-Sleep -Seconds 2
    } while ((Get-Date) -lt $deadline)
    throw "O serviço $Service não ficou saudável em 120 segundos."
}

function Get-InstanceSequence([int]$Count = 8) {
    for ($i = 0; $i -lt $Count; $i++) {
        (Invoke-RestMethod -Uri "$BaseUrl/api/server-info" -TimeoutSec 5).instanceId
    }
}

function Wait-Balanced {
    $deadline = (Get-Date).AddSeconds(40)
    do {
        $sequence = @(Get-InstanceSequence)
        if (@($sequence | Sort-Object -Unique).Count -eq 2) { return }
        Start-Sleep -Seconds 2
    } while ((Get-Date) -lt $deadline)
    throw 'O HAProxy não reintegrou as duas instâncias em 40 segundos.'
}

docker compose config --quiet
Assert-Condition ($LASTEXITCODE -eq 0) 'Configuração Compose inválida.'
$services = @(docker compose config --services)
Assert-Condition ($LASTEXITCODE -eq 0 -and $services.Count -eq 6) 'São esperados exatamente seis serviços.'
foreach ($service in $services) { Wait-ServiceHealthy $service }
Write-Output 'APROVADO: os seis serviços estão saudáveis.'

$homeResponse = Invoke-WebRequest -Uri "$BaseUrl/" -UseBasicParsing -TimeoutSec 5
Assert-Condition ($homeResponse.StatusCode -eq 200 -and $homeResponse.Content -match 'Registro de Imóveis em Blockchain') 'Página inicial inválida.'
Assert-Condition ((Invoke-RestMethod -Uri "$BaseUrl/actuator/health" -TimeoutSec 5).status -eq 'UP') 'Saúde web inválida.'
Wait-Balanced
$sequence = @(Get-InstanceSequence 10)
Assert-Condition (@($sequence | Sort-Object -Unique).Count -eq 2) 'As duas instâncias devem responder.'
for ($i = 0; $i -lt $sequence.Count; $i++) {
    Assert-Condition ($sequence[$i] -in @('WEB-01', 'WEB-02')) 'Identificação web inesperada.'
    if ($i -gt 0) { Assert-Condition ($sequence[$i] -ne $sequence[$i - 1]) 'Round Robin não alternou as instâncias.' }
}
Write-Output "APROVADO: Round Robin: $($sequence -join ', ')."

# O finally restaura web1 mesmo se uma asserção falhar durante a simulação.
try {
    docker compose stop web1
    Assert-Condition ($LASTEXITCODE -eq 0) 'Falha ao parar web1.'
    # Considera inter=2s, fall=3 e o timeout de conexão de cada check.
    Start-Sleep -Seconds 15
    $sequence = @(Get-InstanceSequence 10)
    Assert-Condition (@($sequence | Where-Object { $_ -ne 'WEB-02' }).Count -eq 0) 'O atendimento não continuou exclusivamente em WEB-02.'
    Write-Output 'APROVADO: dez requisições atendidas por WEB-02 com web1 desligada.'
}
finally {
    docker compose start web1
    Assert-Condition ($LASTEXITCODE -eq 0) 'Falha ao restaurar web1.'
    Wait-ServiceHealthy 'web1'
}
Wait-Balanced
Write-Output 'APROVADO: WEB-01 reintegrada ao balanceamento.'

foreach ($index in 1..3) {
    $body = docker compose exec -T web1 wget -q -T 5 -O - "http://blockchain${index}:8080/api/node-info"
    Assert-Condition ($LASTEXITCODE -eq 0) "Falha na comunicação HTTP interna com blockchain$index."
    $node = $body | ConvertFrom-Json
    $expectedRole = if ($index -eq 1) { 'COORDENADOR' } else { 'REPLICA' }
    Assert-Condition ($node.nodeId -eq "BLOCKCHAIN-0$index" -and $node.role -eq $expectedRole) "Identificação ou função inválida em blockchain$index."
    Write-Output "APROVADO: HTTP interno -> $($node.nodeId), $($node.role)."
}
docker compose ps
Assert-Condition ($LASTEXITCODE -eq 0) 'Falha ao consultar os contêineres.'
Write-Output 'Todos os testes de infraestrutura foram aprovados. Os seis serviços permanecem em execução.'
