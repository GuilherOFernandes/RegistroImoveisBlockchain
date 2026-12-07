package br.edu.ifce.registroimoveis.web.blockchain;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {
    @ExceptionHandler(RemoteNodeException.class)
    ResponseEntity<Object> remote(RemoteNodeException exception) {
        return ResponseEntity.status(exception.status()).body(new ApiError(exception.code(), exception.getMessage(), exception.proposalId(), exception.validation()));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> unexpected(Exception exception) {
        logger.error("Falha interna ao atender uma requisição.", exception);
        return ResponseEntity.status(500).body(new ApiError("ERRO_INTERNO", "Não foi possível atender à solicitação com segurança."));
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception exception, Object body, HttpHeaders headers,
                                                            HttpStatusCode status, WebRequest request) {
        return new ResponseEntity<>(new ApiError(status.value() == 400 ? "DADOS_INVALIDOS" : "REQUISICAO_INVALIDA",
                status.value() == 404 ? "O recurso solicitado não foi encontrado." : "A requisição não corresponde ao formato ou método esperado."), headers, status);
    }
}
