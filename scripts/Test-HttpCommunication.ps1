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
        $bodyText = $reader.ReadToEnd()
        try { $bodyData = $bodyText | ConvertFrom-Json } catch { $bodyData = $bodyText }
        return @{ Status = [int]$response.StatusCode; Body = $bodyData; Node = $response.Headers['X-Blockchain-Node'] }
    } finally { $reader.Dispose(); $response.Dispose() }
}

$monitor = Invoke-Api '/api/nodes'
Assert-Condition ($monitor.Status -eq 200 -and @($monitor.Body).Count -eq 3) 'O monitoramento deve apresentar os três nós.'
$available = @($monitor.Body | Where-Object { $_.disponivel }).Count
if ($available -gt 0) {
    $chain = Invoke-Api '/api/blockchain'
    Assert-Condition ($chain.Status -eq 200 -and @($chain.Body).Count -ge 1) 'A consulta deve apresentar a cadeia confirmada.'
    Assert-Condition ($chain.Node -in @('BLOCKCHAIN-01', 'BLOCKCHAIN-02', 'BLOCKCHAIN-03')) 'Origem da consulta ausente.'
    $validation = Invoke-Api '/api/blockchain/validate'
    Assert-Condition ($validation.Status -eq 200 -and $validation.Body.valid) 'A blockchain deve ser válida.'
    $properties = Invoke-Api '/api/properties'
    Assert-Condition ($properties.Status -eq 200) 'A listagem deve estar disponível.'
    if ($null -ne $properties.Body -and @($properties.Body).Count -gt 0) {
        $id = [Uri]::EscapeDataString(@($properties.Body)[0].imovelId)
        $history = Invoke-Api "/api/properties/$id/history"
        Assert-Condition ($history.Status -eq 200 -and @($history.Body).Count -ge 1) 'O histórico deve apresentar os blocos confirmados.'
    }
    Write-Output "APROVADO: consultas HTTP ao estado confirmado, origem $($chain.Node)."
} else {
    Assert-Condition ((Invoke-Api '/api/blockchain').Status -eq 503) 'Sem nós, a consulta deve retornar 503.'
}
# Este roteiro é somente de consulta: não cria imóveis nem pressupõe uma cadeia vazia.
Assert-Condition ((Invoke-Api '/internal/proposals' 'POST' '{}').Status -eq 404) 'Rotas internas não podem ser expostas pelo HAProxy.'
Assert-Condition ((Invoke-Api '/actuator/health').Status -eq 200) 'A saúde web deve ser independente dos nós.'
Write-Output "APROVADO: monitoramento com $available de 3 nós disponíveis e isolamento dos endpoints internos."
