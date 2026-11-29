# Registro de Imóveis com Blockchain

## Sobre o projeto

Projeto acadêmico da disciplina de Sistemas Distribuídos do curso de Ciência da Computação do IFCE, voltado ao registro e à transferência de propriedades de imóveis por meio de uma blockchain privada simplificada.

A implementação atual disponibiliza a infraestrutura distribuída, uma página inicial com identificação da instância web, endpoints de identificação e saúde e uma blockchain em memória com operações internas de cadastro, listagem, transferência e histórico de imóveis. Essas operações ainda não estão disponíveis na interface gráfica ou por endpoints imobiliários. Persistência e replicação entre nós não estão implementadas.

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

O núcleo da blockchain fica no pacote `core` da aplicação `blockchain-node`. Cada bloco imutável contém `index`, `timestamp` em UTC, `data`, `previousHash` e `hash`. Todos os nós iniciam com o mesmo bloco gênese, com índice zero, data fixa em `2026-01-01T00:00:00Z`, conteúdo fixo e hash anterior de 64 zeros.

O SHA-256 é calculado sobre um objeto JSON compacto em UTF-8 com os campos `index`, `timestamp`, `data` e `previousHash`, nessa ordem, sem incluir `hash`. O timestamp usa a representação ISO-8601 do `Instant`. As propriedades dos objetos em `data` são ordenadas por nome recursivamente, inclusive dentro de arrays; a ordem dos elementos dos arrays é preservada. Números decimais são normalizados sem zeros finais ou expoentes, de modo que `1` e `1.0` produzam a mesma representação. Essa é uma convenção própria do projeto, não uma implementação do RFC 8785. Ao desserializar dados numéricos de alta precisão, deve-se preservar os decimais com `USE_BIG_DECIMAL_FOR_FLOATS` do Jackson.

A criação de um candidato não altera a cadeia. A inclusão local valida o candidato em relação à cadeia atual e é sincronizada para rejeitar candidatos obsoletos. Não há endpoints de escrita nem confirmação distribuída. A validação verifica o gênese, os índices, os hashes e os vínculos entre blocos; uma cadeia com todos os hashes e vínculos recalculados pode passar nessa verificação estrutural.

As regras imobiliárias ficam no pacote `property`, separado do núcleo genérico. A blockchain é a única fonte dos registros: listagens e históricos são reconstruídos na ordem dos blocos, sem coleção persistente adicional. As datas oficiais vêm dos timestamps dos blocos. Operações desconhecidas, malformadas ou semanticamente inconsistentes interrompem a consulta com erro de domínio, mesmo que os hashes sejam válidos.

Identificadores, endereços e nomes usam normalização Unicode NFC, remoção de espaços nas extremidades e redução de sequências de espaços a um único espaço. Identificadores são convertidos para maiúsculas com `Locale.ROOT`. Os nomes preservam a grafia informada, mas são comparados sem diferenciar maiúsculas de minúsculas; acentos permanecem significativos. A preparação de candidatos não altera a cadeia. A inclusão interna local revalida a operação e usa o mesmo monitor da blockchain para coordenar validação, criação e inclusão, sem representar confirmação distribuída.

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
```

O roteiro aguarda os serviços ficarem saudáveis, verifica o Round Robin, interrompe temporariamente `web1`, confirma o atendimento por `web2`, restaura `web1` e verifica sua reintegração. Também testa a comunicação HTTP interna com os três nós blockchain. A opção `-ExecutionPolicy Bypass` vale somente para o processo iniciado.

Para observar o balanceamento manualmente no PowerShell:

```powershell
1..10 | ForEach-Object { (Invoke-RestMethod http://localhost:8080/api/server-info).instanceId }
```

Com as duas instâncias saudáveis, as respostas devem alternar entre `WEB-01` e `WEB-02`. Evite outras requisições simultâneas durante essa verificação.
