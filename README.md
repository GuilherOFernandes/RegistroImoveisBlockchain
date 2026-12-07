# Registro de Imóveis com Blockchain

## Sobre o projeto

Projeto acadêmico de Sistemas Distribuídos do curso de Ciência da Computação do IFCE para registro e transferência de imóveis em uma blockchain privada simplificada. A aplicação oferece APIs REST para cadastro, transferência, listagem, histórico e monitoramento. A página inicial identifica a instância web; não há interface gráfica imobiliária.

## Tecnologias utilizadas

- Java 21 LTS, Spring Boot, Spring Web, Actuator e Thymeleaf.
- HTML, CSS e JavaScript.
- Maven, Maven Wrapper e JUnit.
- Docker, Docker Compose e HAProxy.

## Arquitetura

| Serviço | Responsabilidade |
|---|---|
| `haproxy` | Entrada HTTP na porta 8080, Round Robin e saúde das instâncias web |
| `web1` / `web2` | API intermediária e página inicial, identificadas como WEB-01 e WEB-02 |
| `blockchain1` | Coordenador fixo que valida e ordena as escritas |
| `blockchain2` / `blockchain3` | Réplicas que validam, armazenam e confirmam os mesmos blocos |

São seis serviços em uma rede interna compartilhada. Somente o HAProxy publica uma porta no computador; cada nó possui um volume reservado para armazenamento futuro. As instâncias web não persistem imóveis e sua saúde independe dos nós blockchain.

A blockchain é a única fonte dos imóveis e históricos. Cada bloco imutável contém `index`, `timestamp` UTC, `data`, `previousHash` e `hash`. O gênese é fixo. O SHA-256 utiliza JSON UTF-8 determinístico: campos explícitos, propriedades ordenadas recursivamente, números normalizados e ordem dos arrays preservada. A reconstrução aplica cadastro e transferências sequencialmente, rejeitando inconsistências estruturais e semânticas. Identificadores e nomes usam Unicode NFC e espaços normalizados; identificadores são convertidos para maiúsculas e nomes são comparados sem distinguir maiúsculas e minúsculas, mantendo acentos significativos.

Uma escrita só retorna sucesso depois de o coordenador e pelo menos uma réplica armazenarem o bloco em suas cadeias confirmadas. O mesmo candidato é enviado às duas réplicas, sem recriar índice, timestamp ou hash. Um health check não é voto de armazenamento. Escritas no coordenador são sequenciais; chamadas HTTP não mantêm bloqueada a cadeia consultável.

| Estado | Significado e transição |
|---|---|
| `PREPARED` | Candidato armazenado provisoriamente, invisível às consultas |
| `COMMIT_DECIDED` | Coordenador recebeu preparo explícito de uma réplica e registrou decisão irrevogável |
| `CONFIRMED` | Réplica verificou a decisão e aplicou o bloco; coordenador aplica após verificar ao menos uma confirmação remota |
| `CANCELLED` | Sem decisão de confirmação, a proposta foi cancelada e não pode ser confirmada posteriormente |

Cada proposta é identificada pelo hash e pela época do processo coordenador. Antes de reservar uma nova proposta, a réplica verifica sua existência, identidade, época, índice, hash e estado no coordenador configurado. Mensagens válidas já conhecidas são idempotentes. As réplicas também verificam a decisão antes de confirmar ou cancelar. Uma resposta perdida é investigada pela consulta de estado; não é tratada automaticamente como ausência de armazenamento.

`SEM_MAIORIA` indica cancelamento sem confirmação. `RESULTADO_INCERTO` indica decisão existente cuja aplicação não pôde ser verificada. `CANCELAMENTO_PENDENTE` indica limpeza remota incerta. Propostas não resolvidas bloqueiam novas escritas com `OPERACAO_PENDENTE`; a resposta inclui `propostaId` para consulta e resolução internas. Uma decisão de confirmação nunca é cancelada por falha de comunicação.

Uma falha inesperada anterior à decisão registra cancelamento e preserva os destinos possivelmente contatados para resolução. Cada destino recebe no máximo uma tentativa de cancelamento por rodada. A resolução interna também pode cancelar um preparo interrompido sem decisão; uma decisão de confirmação permanece irrevogável.

Leituras web tentam coordenador, primeira réplica e segunda réplica. `X-Blockchain-Node` identifica a origem. Erros de integridade não são mascarados por outra resposta de sucesso. Um 404 do coordenador determina inexistência; um 404 de réplica leva à próxima tentativa e, sem conclusão segura, retorna 503. POSTs seguem exclusivamente ao coordenador, sem repetição automática ou redirecionamento.

As URLs usam `COORDINATOR_URL` e `REPLICA_URLS`, com nomes Docker. `COORDINATOR_ID` identifica o coordenador esperado (padrão `BLOCKCHAIN-01`). Conexão e leitura usam `HTTP_CONNECT_TIMEOUT=1s` e `HTTP_READ_TIMEOUT=2s`. O web-app usa `HTTP_WRITE_TIMEOUT=60s` para aguardar as etapas de replicação; o HAProxy permite 90 segundos. Os padrões atendem ao Compose fornecido; alterações nos limites internos exigem revisar o orçamento de escrita.

**Limitações:** cadeias, propostas e decisões existem somente em memória. Reiniciar um processo apaga seu estado; reinícios parciais podem perder decisões e deixar cadeias divergentes. A confirmação garante armazenamento em memória no momento da resposta, não durabilidade após reinícios. Não há recuperação automática, envio da cadeia completa, eleição, persistência ou tolerância a nós maliciosos. Uma réplica atrasada rejeita candidatos incompatíveis. O protocolo pressupõe a rede Docker interna confiável e não usa autenticação criptográfica. Uma cadeia inteiramente recalculada pode passar na validação estrutural.

## Pré-requisitos

- Docker em execução com contêineres Linux e Docker Compose com suporte a `--wait`.
- Porta 8080 disponível e internet no primeiro build.
- PowerShell para os roteiros de validação.

Java e Maven locais não são necessários.

## Como executar

Na raiz do projeto:

```sh
docker compose config --quiet
docker compose build
docker compose up -d --wait --wait-timeout 180
```

Acesse [http://localhost:8080](http://localhost:8080).

| Método | Endpoint externo | Finalidade |
|---|---|---|
| GET | `/api/properties` | Listar imóveis confirmados |
| GET | `/api/properties/{id}/history` | Histórico de propriedade |
| GET | `/api/blockchain` | Cadeia confirmada local |
| GET | `/api/blockchain/validate` | Integridade e consistência imobiliária |
| GET | `/api/nodes` | Saúde e identificação dos três nós |
| POST | `/api/properties` | Cadastro: 201 após confirmação por maioria |
| POST | `/api/properties/{id}/transfer` | Transferência: 200 após confirmação por maioria |

As respostas de escrita incluem `propostaId`, `bloco` com índice e hash, `imovel` e `mensagem`. Erros usam `codigo`, `mensagem` e, quando conhecido, `propostaId`. São utilizados 400 para dados inválidos, 404 para imóvel inexistente, 409 para conflitos, 503 para falta de maioria ou resultado incerto e 500 para inconsistência interna. Réplicas rejeitam escritas imobiliárias diretas com 409.

Identificadores aceitam somente letras ASCII, números, hífen e underscore (`[A-Za-z0-9_-]+`). Espaços externos são removidos e letras são convertidas para maiúsculas. Cadastro, histórico e transferência usam a mesma regra. Nomes e endereços continuam aceitando acentos em UTF-8. Cadeias com identificadores incompatíveis são rejeitadas na reconstrução sem alteração automática dos registros.

Exemplos no PowerShell:

```powershell
Invoke-RestMethod -Method Post -Uri http://localhost:8080/api/properties -ContentType 'application/json; charset=utf-8' -Body '{"imovelId":"IMV001","endereco":"Rua A, 100","proprietario":"Maria Silva"}'
Invoke-RestMethod -Method Post -Uri http://localhost:8080/api/properties/IMV001/transfer -ContentType 'application/json; charset=utf-8' -Body '{"novoProprietario":"Joao Santos"}'
Invoke-RestMethod http://localhost:8080/api/properties/IMV001/history
Invoke-RestMethod http://localhost:8080/api/nodes
```

Os nós mantêm `/api/node-info` e `/actuator/health`. A página inicial e `/api/server-info` continuam disponíveis no web-app.

| Método | Endpoint interno dos nós | Finalidade |
|---|---|---|
| POST | `/internal/proposals` | Preparar candidato em uma réplica |
| GET | `/internal/proposals/{id}` | Consultar proposta e decisão |
| POST | `/internal/proposals/{id}/confirm` | Aplicar decisão verificada |
| POST | `/internal/proposals/{id}/cancel` | Registrar cancelamento verificado, inclusive antes de preparo atrasado |
| POST | `/internal/proposals/{id}/resolve` | Coordenador reenvia a decisão idempotente de uma proposta conhecida |

Essas rotas não são expostas pelo web-app nem pelo HAProxy. Para consultar e resolver uma proposta conhecida dentro da rede:

```powershell
$proposalId = 'HASH_DA_PROPOSTA'
docker compose exec -T web1 wget -qO- "http://blockchain1:8080/internal/proposals/$proposalId"
docker compose exec -T web1 wget -qO- --post-data= "http://blockchain1:8080/internal/proposals/$proposalId/resolve"
```

A resolução não transfere a cadeia completa nem recupera dados perdidos por reinicialização. Não repita automaticamente um POST imobiliário após resultado incerto.

```sh
docker compose ps
docker compose logs --tail 100
docker compose down
```

`down` preserva os volumes, mas encerra os processos e perde os dados atuais, que ainda não são gravados nesses volumes.

## Testes

Os builds executam os testes das duas aplicações. Para repetir sem cache:

```sh
docker compose --progress plain build --no-cache web1 blockchain1
```

Os testes cobrem integridade, regras imobiliárias, HTTP, maioria, falhas parciais, idempotência, concorrência e visibilidade dos candidatos pendentes.

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Test-Infrastructure.ps1
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Test-HttpCommunication.ps1
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Test-MajorityConfirmation.ps1
```

O primeiro roteiro verifica Round Robin e continuidade com uma instância web desligada. O segundo consulta o estado atual sem pressupor uma cadeia vazia ou alterar seus dados. O terceiro valida cadastros e transferências com acentos, identificadores, igualdade das cadeias, maioria com uma réplica, bloqueios sem maioria ou coordenador, réplicas desatualizadas e indisponibilidade total. Também pausa as réplicas para verificar timeout real, cancelamento pendente e resolução após a retomada, além de executar os dois roteiros anteriores.

**O roteiro de maioria reinicializa explicitamente os três nós entre cenários, descartando seus dados em memória.** Também reinicia os clientes web para limpar conexões e caches DNS e aguarda a prontidão HTTP antes das escritas. Ao terminar, deixa os seis serviços saudáveis e as três cadeias sincronizadas com um cadastro e uma transferência de exemplo. Não utiliza remoção de volumes ou comandos globais de limpeza. `-ExecutionPolicy Bypass` vale somente para o processo iniciado.
