# Registro de Imóveis com Blockchain

## Sobre o projeto

Projeto acadêmico da disciplina de Sistemas Distribuídos do curso de Ciência da Computação do IFCE, voltado ao registro e à transferência de propriedades de imóveis por meio de uma blockchain privada simplificada.

A implementação atual disponibiliza a infraestrutura distribuída, uma página inicial com identificação da instância web e consultas REST de imóveis, histórico, blockchain e disponibilidade dos nós. A blockchain permanece em memória. As operações internas de cadastro e transferência possuem contratos REST, mas sua confirmação está bloqueada enquanto não houver confirmação distribuída por maioria. Não há interface gráfica imobiliária, persistência ou replicação entre nós.

## Tecnologias utilizadas

- Java 21 LTS e Spring Boot.
- Spring Web, Thymeleaf e Actuator.
- HTML, CSS e JavaScript.
- Maven e Maven Wrapper.
- JUnit.
- Docker e Docker Compose.
- HAProxy.

## Arquitetura

O ambiente possui seis serviços:

| Serviço | Responsabilidade |
|---|---|
| `haproxy` | Receber requisições HTTP, distribuir a carga por Round Robin e verificar a saúde das instâncias web. |
| `web1` | Executar a aplicação web com identificação `WEB-01`. |
| `web2` | Executar a aplicação web com identificação `WEB-02`. |
| `blockchain1` | Executar o nó configurado como coordenador fixo. |
| `blockchain2` | Executar um nó configurado como réplica. |
| `blockchain3` | Executar um nó configurado como réplica. |

Os serviços se comunicam por uma rede Docker interna. Somente o HAProxy publica a porta 8080 no computador. Cada nó blockchain possui um volume independente reservado para armazenamento; as instâncias web não persistem dados de imóveis.

O HAProxy retira instâncias web indisponíveis do balanceamento e as reintegra após a recuperação. A execução da aplicação web não depende da disponibilidade dos nós blockchain.

O pacote `core` mantém blocos imutáveis com `index`, `timestamp` em UTC, `data`, `previousHash` e `hash`. O gênese é idêntico em todos os nós: índice zero, timestamp `2026-01-01T00:00:00Z`, conteúdo fixo e hash anterior de 64 zeros. O SHA-256 usa JSON compacto em UTF-8 com os quatro primeiros campos, nessa ordem. As propriedades de `data` são ordenadas recursivamente, arrays preservam sua ordem e números decimais são normalizados sem zeros finais ou expoentes. Dados numéricos são desserializados preservando a precisão decimal.

O pacote `property` reconstrói imóveis e históricos diretamente dos blocos, na ordem de cadastro, sem coleção persistente adicional. As datas vêm dos timestamps dos blocos. Identificadores, endereços e nomes usam Unicode NFC e espaços normalizados. Identificadores são convertidos para maiúsculas; nomes preservam sua grafia, mas são comparados sem distinguir maiúsculas e minúsculas. Acentos permanecem significativos. A criação de candidatos e a inclusão local são separadas e sincronizadas. A inclusão local não é utilizada pelas rotas REST.

As consultas verificam integridade estrutural e consistência imobiliária. Operações desconhecidas ou inconsistentes geram erro, sem resultados parciais. O encadeamento por hashes não detecta toda adulteração: uma cadeia inteiramente recalculada pode passar na validação estrutural.

O web-app tenta o coordenador e depois as réplicas na ordem configurada. O cabeçalho `X-Blockchain-Node` identifica a origem da resposta. Falhas de comunicação permitem tentar outro nó; erros de integridade interrompem a consulta. Um 404 do coordenador determina a inexistência do imóvel. Um 404 de réplica leva à próxima tentativa; se a conclusão permanecer incerta, a resposta é 503. Leituras de réplicas representam seu estado local, sem garantia de atualização distribuída.

POSTs são enviados uma única vez ao coordenador, sem redirecionamento ou tentativa em réplicas. Uma operação válida recebe 503 (`CONFIRMACAO_INDISPONIVEL`); erros de pré-validação mantêm seus códigos de domínio. Réplicas rejeitam escritas diretas com 409. Nenhuma rota inclui blocos. O monitoramento consulta cada nó individualmente, continua acessível durante indisponibilidade total e não determina integridade ou atualização da cadeia.

`COORDINATOR_URL` e `REPLICA_URLS` configuram as URLs por nomes Docker. `HTTP_CONNECT_TIMEOUT` e `HTTP_READ_TIMEOUT` ajustam conexão e leitura, com padrões de `1s` e `2s`. No web-app, `COORDINATOR_ID` e `REPLICA_IDS` definem as identificações exibidas quando os nós estão indisponíveis. Os padrões correspondem ao Compose e não exigem ajustes para execução local.

## Pré-requisitos

- Docker com suporte a contêineres Linux, em execução.
- Docker Compose com suporte à opção `--wait`.
- Porta 8080 disponível.
- Acesso à internet no primeiro build para baixar imagens e dependências.
- PowerShell para executar o roteiro de testes de infraestrutura.

Os contêineres são construídos com Java 21. Não é necessário instalar Java ou Maven localmente.

## Como executar

Na raiz do projeto, valide a configuração, construa as imagens e inicie os serviços:

```sh
docker compose config --quiet
docker compose build
docker compose up -d --wait --wait-timeout 180
```

Acesse a aplicação em [http://localhost:8080](http://localhost:8080).

As seguintes APIs são acessíveis pelo HAProxy e diretamente nos nós pela rede interna:

| Método | Endpoint | Finalidade |
|---|---|---|
| GET | `/api/properties` | Listar imóveis confirmados localmente |
| GET | `/api/properties/{id}/history` | Consultar histórico |
| GET | `/api/blockchain` | Consultar a cadeia local |
| GET | `/api/blockchain/validate` | Validar integridade e consistência imobiliária |
| POST | `/api/properties` | Pré-validar cadastro; confirmação bloqueada |
| POST | `/api/properties/{id}/transfer` | Pré-validar transferência; confirmação bloqueada |

`GET /api/nodes` existe no web-app; `GET /api/node-info` identifica cada nó na rede interna. A página inicial, `/api/server-info` e `/actuator/health` continuam disponíveis. Erros usam o formato `{"codigo":"...","mensagem":"..."}` e os códigos HTTP 400, 404, 409, 500 ou 503, conforme a causa.

Exemplos no PowerShell:

```powershell
Invoke-RestMethod http://localhost:8080/api/nodes
Invoke-RestMethod http://localhost:8080/api/blockchain
Invoke-RestMethod http://localhost:8080/api/blockchain/validate
Invoke-RestMethod -Method Post -Uri http://localhost:8080/api/properties -ContentType 'application/json' -Body '{"imovelId":"IMV001","endereco":"Rua A, 100","proprietario":"Maria Silva"}'
```

Em uma execução inicial, a cadeia contém somente o gênese, a listagem é vazia e o cadastro retorna 503 sem alterar a cadeia. A transferência recebe um corpo como `{"novoProprietario":"João Santos"}`; o identificador é obtido do caminho da requisição.

Para consultar o estado dos contêineres e os logs:

```sh
docker compose ps
docker compose logs --tail 100
```

Para encerrar e remover os contêineres e as redes do projeto, preservando os volumes:

```sh
docker compose down
```

## Testes

O build das imagens executa os testes automatizados das duas aplicações. Para executá-los novamente sem reutilizar o cache do build:

```sh
docker compose --progress plain build --no-cache web1 blockchain1
```

Os testes verificam a inicialização das aplicações, a configuração das instâncias e dos nós, a página inicial e os endpoints de identificação e saúde. Também cobrem hashes determinísticos, bloco gênese, encadeamento, integridade, serialização JSON, proteção dos dados e inclusões concorrentes, além das regras de cadastro, transferência, reconstrução dos imóveis e histórico de propriedade.

Com os serviços iniciados, execute o roteiro de infraestrutura no PowerShell:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Test-Infrastructure.ps1
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Test-HttpCommunication.ps1
```

O roteiro aguarda os serviços ficarem saudáveis, verifica o Round Robin, interrompe temporariamente `web1`, confirma o atendimento por `web2`, restaura `web1` e verifica sua reintegração. Também testa a comunicação HTTP interna com os três nós blockchain. A opção `-ExecutionPolicy Bypass` vale somente para o processo iniciado.

O segundo roteiro verifica consultas pelo coordenador e pelas réplicas, desliga progressivamente os nós blockchain e confirma o tratamento da indisponibilidade total, o monitoramento e a independência dos health checks web. As escritas permanecem bloqueadas. Os nós são restaurados em um bloco `finally`, aguardando os seis serviços ficarem saudáveis. Os testes automatizados também cobrem timeouts, respostas inválidas, erros de domínio e ausência de repetição ou redirecionamento de POSTs.

Para observar o balanceamento manualmente no PowerShell:

```powershell
1..10 | ForEach-Object { (Invoke-RestMethod http://localhost:8080/api/server-info).instanceId }
```

Com as duas instâncias saudáveis, as respostas devem alternar entre `WEB-01` e `WEB-02`. Evite outras requisições simultâneas durante essa verificação.
