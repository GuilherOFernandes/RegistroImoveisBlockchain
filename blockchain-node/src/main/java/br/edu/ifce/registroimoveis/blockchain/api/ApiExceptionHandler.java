package br.edu.ifce.registroimoveis.blockchain.api;

import br.edu.ifce.registroimoveis.blockchain.property.PropertyDomainException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {
    @ExceptionHandler(PropertyDomainException.class)
    ResponseEntity<Object> domain(PropertyDomainException exception) {
        return switch (exception.code()) {
            case INVALID_INPUT -> error(400, "DADOS_INVALIDOS", exception.getMessage());
            case PROPERTY_NOT_FOUND -> error(404, "IMOVEL_NAO_ENCONTRADO", exception.getMessage());
            case DUPLICATE_PROPERTY -> error(409, "IMOVEL_DUPLICADO", exception.getMessage());
            case SAME_OWNER -> error(409, "PROPRIETARIO_INALTERADO", exception.getMessage());
            case OPERATION_CONFLICT -> error(409, "CONFLITO_DE_OPERACAO", exception.getMessage());
            case STRUCTURAL_INTEGRITY -> error(500, "INTEGRIDADE_INVALIDA", exception.getMessage());
            case SEMANTIC_INCONSISTENCY -> error(500, "OPERACAO_INCONSISTENTE", exception.getMessage());
        };
    }

    @ExceptionHandler(ApiException.class)
    ResponseEntity<Object> api(ApiException exception) {
        return ResponseEntity.status(exception.status()).body(new ApiError(exception.code(), exception.getMessage(), exception.proposalId()));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> unexpected(Exception exception) {
        logger.error("Falha interna ao atender uma requisição.", exception);
        return error(500, "ERRO_INTERNO", "Não foi possível atender à solicitação com segurança.");
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception exception, Object body, HttpHeaders headers,
                                                            HttpStatusCode status, WebRequest request) {
        var message = status.value() == 404 ? "O recurso solicitado não foi encontrado."
                : "A requisição não corresponde ao formato ou método esperado.";
        return new ResponseEntity<>(new ApiError(status.value() == 400 ? "DADOS_INVALIDOS" : "REQUISICAO_INVALIDA", message), headers, status);
    }

    private ResponseEntity<Object> error(int status, String code, String message) {
        return ResponseEntity.status(status).body(new ApiError(code, message));
    }
}
