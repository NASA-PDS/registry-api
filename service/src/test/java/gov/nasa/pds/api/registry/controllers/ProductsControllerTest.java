package gov.nasa.pds.api.registry.controllers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import gov.nasa.pds.api.registry.ConnectionContext;
import gov.nasa.pds.api.registry.model.exceptions.SortSearchAfterMismatchException;
import gov.nasa.pds.api.registry.model.exceptions.UnhandledException;
import gov.nasa.pds.model.PropertiesListInner;
import java.util.HashMap;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.client.opensearch._types.OpenSearchException;
import org.opensearch.client.opensearch.core.SearchRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.context.request.ServletWebRequest;

class ProductsControllerTest {
  @Test
  void rejectedFilteredPageReturnsBadRequestWithoutBackendDetails() throws Exception {
    String field = "ops:Harvest_Info.ops:harvest_date_time";
    String date = "2024-01-23T22:53:30.402453Z";
    String query = "(" + field + " ge \"" + date + "\")";
    ConnectionContext context = mock(ConnectionContext.class);
    OpenSearchClient client = mock(OpenSearchClient.class);
    when(context.getOpenSearchClient()).thenReturn(client);
    when(context.getArchiveStatus()).thenReturn(List.of("archived"));
    when(context.getRegistryIndices()).thenReturn(List.of("registry"));
    OpenSearchException rejection = mock(OpenSearchException.class);
    when(rejection.status()).thenReturn(400);
    when(rejection.getMessage()).thenReturn("internal search details");
    when(client.search(any(SearchRequest.class), eq(HashMap.class))).thenThrow(rejection);

    ProductsController controller = new ProductsController(context, null, new ObjectMapper());
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/products");
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    try (var properties = mockStatic(ProductsController.class)) {
      properties.when(() -> ProductsController.productPropertiesList(context))
          .thenReturn(ResponseEntity.ok(List.of(new PropertiesListInner().property(field))));
      var error = assertThrows(SortSearchAfterMismatchException.class,
          () -> controller.productList(null, null, 2, query, List.of(field), List.of(date), null, null));
      var response = new RegistryApiResponseEntityExceptionHandler()
          .missSort(error, new ServletWebRequest(request));
      assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
      assertTrue(response.getBody().toString().contains("search-after"));
      assertFalse(response.getBody().toString().contains("internal search details"));

      when(rejection.status()).thenReturn(503);
      assertThrows(UnhandledException.class,
          () -> controller.productList(null, null, 2, query, List.of(field), List.of(date), null, null));
    } finally {
      RequestContextHolder.resetRequestAttributes();
    }
  }
}
