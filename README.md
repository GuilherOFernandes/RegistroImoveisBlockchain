# Registro de Imóveis com Blockchain

## Sobre o projeto

Projeto acadêmico de Sistemas Distribuídos do curso de Ciência da Computação do IFCE para cadastro e transferência de imóveis em uma blockchain privada simplificada. As APIs permitem consultar imóveis, histórico, cadeia e monitoramento. A interface web responsiva permite gerenciar imóveis, consultar a blockchain, verificar a integridade e acompanhar a rede. Cada página identifica a instância web que a renderizou.

## Tecnologias utilizadas

- Java 21, Spring Boot, Spring Web, Actuator e Thymeleaf.
- Maven, Maven Wrapper e JUnit.
- HTML, CSS e JavaScript.
- Docker, Docker Compose e HAProxy.

## Arquitetura

| Serviço | Responsabilidade |
|---|---|
| `haproxy` | Entrada na porta 8080, Round Robin e health checks web |
| `web1` / `web2` | Página inicial e API intermediária, identificadas como WEB-01 e WEB-02 |
| `blockchain1` | Coordenador fixo: valida, ordena e decide as escritas |
| `blockchain2` / `blockchain3` | Réplicas: validam, persistem e recuperam os mesmos blocos |

São seis serviços. Somente o HAProxy publica uma porta; os nós utilizam três volumes independentes. A saúde web independe dos nós blockchain. Escritas seguem exclusivamente ao coordenador, sem redirecionamento ou repetição automática de POST. Leituras tentam coordenador e réplicas; `X-Blockchain-Node` identifica a origem. Erros de integridade não são mascarados por outra resposta de sucesso.

A blockchain é a única fonte dos imóveis e históricos. Blocos imutáveis contêm `index`, `timestamp` UTC, `data`, `previousHash` e `hash`. O gênese é determinístico e o SHA-256 usa JSON UTF-8 com propriedades ordenadas e números normalizados. A reconstrução rejeita inconsistências estruturais e imobiliárias. Nomes e endereços usam Unicode NFC e espaços normalizados; acentos são preservados.

Uma escrita retorna sucesso somente depois da gravação durável no coordenador e em pelo menos uma réplica. Health checks não são votos. `PREPARED` é um candidato durável e invisível às consultas; `COMMIT_DECIDED` registra uma decisão irrevogável; `CONFIRMED` indica inclusão na cadeia; `CANCELLED` impede confirmação posterior. Pendências bloqueiam novas escritas conflitantes e são resolvidas periodicamente ou pela rota interna de resolução. Falhas de gravação bloqueiam o nó, sem anunciar sucesso.

Cada volume contém `state.json`, com versão, identidade, época durável, cadeia confirmada, propostas, votos, destinos incertos e necessidade de resolução. Cadeia e protocolo são gravados juntos em um arquivo temporário UTF-8 no mesmo diretório, sincronizado e substituído atomicamente; o diretório também é sincronizado. Não há fallback para sobrescrita não atômica. O marcador `initialized.json` distingue primeiro uso de perda posterior do snapshot; `node.lock` impede uso simultâneo do volume.

A época durável identifica a encarnação do armazenamento e permanece nos reinícios. `processEpoch` muda em cada processo. Votos antigos só continuam válidos enquanto os dados duráveis correspondentes existirem. Uma réplica com volume novo precisa armazenar novamente o candidato e obter um voto atualizado para uma decisão pendente.

As réplicas consultam o coordenador na inicialização e periodicamente. Somente extensões confirmadas, integralmente validadas e compatíveis com decisões locais são instaladas. Cadeias menores ou conflitantes são rejeitadas. A rede é consultada fora dos monitores locais; alterações concorrentes invalidam a revisão obtida antes da instalação.

Um arquivo existente vazio, ilegível, incompatível ou corrompido nunca é substituído silenciosamente pelo gênese. Réplicas com metadados legíveis e hashes originais compatíveis podem recuperar os dados a partir do coordenador; antes disso, preservam `state.corrupt.*.json`. Sem evidência suficiente, o nó permanece bloqueado e exige restauração de backup verificado. O coordenador não recupera automaticamente seu armazenamento inválido das réplicas. Uma nova encarnação do coordenador só é ativada após verificar duas réplicas novas e compatíveis, evitando substituir históricos anteriores por uma cadeia vazia.

As aplicações limitam o cache DNS positivo da JVM e as conexões HTTP ociosas a um segundo e desabilitam cache DNS negativo. A comunicação pode apresentar erros transitórios durante recriações; consultas e recuperação são repetidas em intervalos, enquanto escritas de resultado desconhecido não são repetidas automaticamente.

## Pré-requisitos

- Docker em execução com contêineres Linux e Docker Compose com suporte a `--wait`.
- Porta 8080 livre; internet no primeiro build.
- PowerShell para os roteiros de validação.

Java e Maven locais não são necessários. A gravação durável exige suporte a substituição atômica e sincronização de diretório, validado nos volumes Linux do Docker; plataformas sem esses recursos falham explicitamente.

## Como executar

Na raiz do projeto:

```sh
docker compose config --quiet
docker compose build
docker compose up -d --wait --wait-timeout 180
```

Acesse [http://localhost:8080](http://localhost:8080). A primeira ativação do coordenador aguarda a verificação das duas réplicas. Após a ativação, uma réplica disponível é suficiente para novas escritas.

A interface apresenta as seguintes páginas:

| Endereço | Funcionalidade |
|---|---|
| `/` | Visão geral: imóveis, blocos, nós disponíveis e integridade |
| `/imoveis` | Listagem e busca por identificador, endereço ou proprietário |
| `/imoveis/novo` | Cadastro com confirmação real por maioria |
| `/transferencia` | Seleção do imóvel, revisão e confirmação da transferência |
| `/historico` | Histórico cronológico por identificador |
| `/blockchain` | Blocos confirmados, dados e cópia dos hashes completos |
| `/integridade` | Validação real, mensagem e bloco afetado quando informado |
| `/nos` | Disponibilidade e estado dos nós, atualizados a cada 15 segundos |

A identificação WEB-01 ou WEB-02 refere-se à instância que renderizou a página; consultas em segundo plano não a substituem. Falhas de comunicação são exibidas sem presumir contagens ou listas vazias. Resultados de escrita incertos bloqueiam o reenvio naquela tela e orientam a consulta aos registros. A navegação permanece acessível sem nós disponíveis. O monitoramento informa estados de recuperação e integridade quando disponibilizados pelo backend.

| Método | Endpoint externo | Finalidade |
|---|---|---|
| GET | `/api/properties` | Imóveis confirmados |
| GET | `/api/properties/{id}/history` | Histórico completo do imóvel |
| GET | `/api/blockchain` | Cadeia confirmada do nó consultado |
| GET | `/api/blockchain/validate` | Integridade estrutural e imobiliária |
| GET | `/api/nodes` | Saúde e identificação dos três nós |
| POST | `/api/properties` | Cadastro confirmado: HTTP 201 |
| POST | `/api/properties/{id}/transfer` | Transferência confirmada: HTTP 200 |

Identificadores aceitam `[A-Za-z0-9_-]+`, com espaços externos removidos e conversão para maiúsculas. Nomes e endereços aceitam acentos em UTF-8. Cadastro recebe `imovelId`, `endereco` e `proprietario`; transferência recebe `novoProprietario`. Respostas de escrita incluem `propostaId`, `bloco`, `imovel` e `mensagem`. Erros usam `codigo`, `mensagem` e, quando conhecido, `propostaId`: 400 para dados inválidos, 404 para inexistência, 409 para conflito, 503 para indisponibilidade ou resultado incerto e 500 para integridade comprometida. Não repita automaticamente uma escrita após resultado incerto.

| Configuração | Padrão e finalidade |
|---|---|
| `STORAGE_DIRECTORY` | `/app/data` no Compose; `./data` fora dele |
| `COORDINATOR_URL` / `COORDINATOR_ID` | `http://blockchain1:8080` / `BLOCKCHAIN-01` |
| `REPLICA_URLS` | `http://blockchain2:8080,http://blockchain3:8080` |
| `RECOVERY_INTERVAL_MS` / `RECOVERY_INITIAL_DELAY_MS` | 5000 / 1000; intervalos positivos de recuperação |
| `HTTP_CONNECT_TIMEOUT` / `HTTP_READ_TIMEOUT` | 1s / 2s para comunicação interna |
| `HTTP_WRITE_TIMEOUT` | 60s no web-app; HAProxy permite 90s |

Os volumes lógicos são `blockchain1-data`, `blockchain2-data` e `blockchain3-data`, com nomes físicos vinculados ao projeto Compose. Não compartilhe arquivos entre nós. `docker compose down` preserva esses volumes; removê-los elimina cadeia, decisões e identidade durável. Faça backup com os nós parados. Atualizações de instalações antigas sem persistência exigem cuidado prévio com os dados em memória; não há migração automática desse estado.

As rotas internas não são expostas pelo web-app ou HAProxy:

| Rota | Finalidade |
|---|---|
| `POST /internal/proposals` | Preparo durável verificado no coordenador |
| `GET /internal/proposals/{id}` | Estado e decisão |
| `POST /internal/proposals/{id}/confirm` ou `/cancel` | Aplicação idempotente da decisão verificada |
| `POST /internal/proposals/{id}/resolve` | Resolução pelo coordenador |
| `GET /internal/recovery` | Snapshot confirmado e metadados necessários à recuperação |
| `GET /internal/status` | Estado local, identidade durável, processo e ativação |

`/internal/status` distingue cadeia válida, recuperação, divergência, coordenador indisponível e integridade comprometida. Health checks indicam se a cadeia local é utilizável; não substituem validação de propostas.

```sh
docker compose ps
docker compose logs --tail 100
docker compose down
```

## Testes

Os testes web verificam as oito páginas, formulários e os contratos de monitoramento e validação. Como verificação adicional dos padrões HTML, é possível executar `node --test web-app/src/test/javascript/identifier-pattern.test.cjs` com Node.js 22 ou superior; Node.js não é necessário para executar a aplicação.

Os builds executam os testes das duas aplicações. Para repetir sem cache:

```sh
docker compose --progress plain build --no-cache web1 blockchain1
```

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Test-Infrastructure.ps1
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Test-HttpCommunication.ps1
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Test-MajorityConfirmation.ps1
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Test-PersistenceAndRecovery.ps1
```

O primeiro roteiro valida Round Robin e continuidade web; o segundo apenas consulta os dados. O roteiro de maioria acrescenta registros com IDs únicos e verifica falhas, timeout, cancelamento e recuperação sem apagar o histórico nem reiniciar os clientes web para corrigir DNS.

O roteiro de persistência cria automaticamente um projeto isolado `registro-test-*` na porta 18080, com imagens, redes e três volumes próprios. Valida T07 (recuperação e reintegração), T08 (adulteração) e T09 (reinício e recriação), mudança real de IP, pendências duráveis e os três roteiros anteriores. Aceita `-Port`, `-ProjectName`, `-SkipBuild` e `-KeepEnvironment`. Não exclui volumes; ao terminar, preserva os dados e evidências nos volumes de teste e em `blockchain-node/target/<projeto>`.

Para demonstrar adulteração, utilize esse roteiro isolado: ele para uma réplica, copia seu snapshot, altera um campo sem recalcular o hash e observa o bloqueio antes da recuperação automática. Não adultere arquivos dos volumes de uma instalação em uso.

**Limitações:** coordenador fixo, sem eleição; não há tolerância a nós maliciosos, restauração automática de arquivos sem evidência verificável ou proteção contra perda simultânea de todos os volumes. Um histórico e seus metadados inteiramente reconstruídos por um invasor podem exigir verificação externa. As garantias de durabilidade dependem do filesystem e do armazenamento físico respeitarem as sincronizações solicitadas.