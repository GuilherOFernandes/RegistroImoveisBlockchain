package br.edu.ifce.registroimoveis.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "INSTANCE_ID=WEB-TESTE")
class WebApplicationTests {
    @ParameterizedTest
    @CsvSource({"/imoveis,imoveis", "/imoveis/novo,cadastro", "/transferencia,transferencia", "/historico,historico", "/blockchain,blockchain", "/integridade,integridade", "/nos,nos"})
    void pagesRenderNavigationAndTheServerInstanceWithoutDependingOnBlockchain(String path, String page) {
        var response = http.getForEntity(path, String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("data-page=\"" + page + "\"", "WEB-TESTE", "Instância desta página", "id=\"sidebar\"");
    }

    @Test void formsAndTransferConfirmationAreRenderedWithAccessibleLabels() {
        assertThat(http.getForObject("/imoveis/novo", String.class)).contains("name=\"imovelId\"", "name=\"endereco\"", "name=\"proprietario\"", "[A-Za-z0-9_\\-]+");
        assertThat(http.getForObject("/transferencia", String.class)).contains("name=\"novoProprietario\"", "id=\"transfer-dialog\"", "Confirmar transferência", "aria-labelledby=\"transfer-dialog-title\"");
    }
    @Autowired
    private TestRestTemplate http;

    @Autowired
    private InstanceProperties instance;

    @Test
    void contextLoadsWithConfiguredInstance() {
        assertThat(instance.id()).isEqualTo("WEB-TESTE");
    }

    @Test
    void serverInfoIdentifiesTheInstance() {
        var response = http.getForEntity("/api/server-info", ServerInfoController.ServerInfo.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isEqualTo(new ServerInfoController.ServerInfo("WEB-TESTE"));
    }

    @Test
    void homeRendersProjectAndInstance() {
        var response = http.getForEntity("/", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("Registro de Imóveis em Blockchain", "WEB-TESTE", "lang=\"pt-BR\"");
    }

    @Test
    void healthReportsAvailable() {
        var response = http.getForEntity("/actuator/health", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("\"status\":\"UP\"");
    }

    @Test
    void staticAssetsAreAvailable() {
        assertThat(http.getForEntity("/css/style.css", String.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(http.getForEntity("/js/app.js", String.class).getStatusCode()).isEqualTo(HttpStatus.OK);
    }
}
