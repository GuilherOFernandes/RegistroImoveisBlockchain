# Registro de Imóveis com Blockchain

## Sobre o projeto

Projeto acadêmico da disciplina de Sistemas Distribuídos do curso de Ciência da Computação do IFCE, voltado ao registro e à transferência de propriedades de imóveis por meio de uma blockchain privada simplificada.

A implementação atual disponibiliza a infraestrutura distribuída, uma página inicial com identificação da instância web e endpoints de identificação e saúde dos serviços. O registro de imóveis e os mecanismos de blockchain e replicação ainda não estão implementados.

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

Os testes verificam a inicialização das aplicações, a configuração das instâncias e dos nós, a página inicial e os endpoints de identificação e saúde.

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
