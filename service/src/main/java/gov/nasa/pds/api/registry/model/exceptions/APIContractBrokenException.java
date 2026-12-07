package gov.nasa.pds.api.registry.model.exceptions;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;

import jakarta.validation.ConstraintViolationException;

import java.io.Serial;

public class APIContractBrokenException extends RegistryApiException{
  
    private static final Logger log = LoggerFactory.getLogger(APIContractBrokenException.class);
    
    @Serial
    private static final long serialVersionUID = 2026697251322082840L;


    public APIContractBrokenException(String message) {
    super("API Contract Broken: " + message);
  }

  public APIContractBrokenException(ConstraintViolationException e) {
    super("API Contract Broken: " + e.getMessage());
  }

  public APIContractBrokenException(MethodArgumentNotValidException e) {
    super("API Contract Broken: " + e.getMessage());
  }

  public APIContractBrokenException(HandlerMethodValidationException e) {
    super("API Contract Broken: " + e.getMessage());
  }

  public APIContractBrokenException(HttpMessageNotReadableException e) {
    super("API Contract Broken: " + e.getMessage());
  }
}






   