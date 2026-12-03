package ro.mycode.onlineshop.ai.shop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import ro.mycode.onlineshop.ai.shop.dto.CategoryResponse;
import ro.mycode.onlineshop.ai.shop.dto.OrderResponse;
import ro.mycode.onlineshop.ai.shop.dto.PageResponse;
import ro.mycode.onlineshop.ai.shop.dto.ProductResponse;
import ro.mycode.onlineshop.ai.system.AppProperties;
import tools.jackson.databind.json.JsonMapper;

class ShopApiClientTest {

    private MockRestServiceServer server;
    private ShopApiClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new ShopApiClient(builder, new AppProperties(
                new AppProperties.Shop("http://shop"),
                new AppProperties.Cors(List.of("http://localhost:5173")),
                new AppProperties.Mcp("http://localhost/mcp", "online-shop-mcp")),
                JsonMapper.builder().build());
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
        MDC.clear();
    }

    @Test
    void searchProductsSendsFiltersAndParsesPage() {
        // Arrange
        server.expect(requestTo("http://shop/api/products?search=key&categoryId=1&page=2&size=12"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {"content":[{"id":1,"name":"Mechanical Keyboard","description":"d","price":349.90,
                        "stock":12,"createdAt":"2026-11-01T10:00:00Z","category":{"id":1,"name":"Peripherals"}}],
                        "page":2,"size":12,"totalElements":25,"totalPages":3}
                        """, MediaType.APPLICATION_JSON));

        // Act
        PageResponse<ProductResponse> page = client.searchProducts("key", 1L, 2);

        // Assert
        assertThat(page.totalPages()).isEqualTo(3);
        assertThat(page.content()).extracting(ProductResponse::name).containsExactly("Mechanical Keyboard");
    }

    @Test
    void listCategoriesParsesList() {
        // Arrange
        server.expect(requestTo("http://shop/api/categories"))
                .andRespond(withSuccess("[{\"id\":1,\"name\":\"Peripherals\"}]", MediaType.APPLICATION_JSON));

        // Act
        List<CategoryResponse> categories = client.listCategories();

        // Assert
        assertThat(categories).containsExactly(new CategoryResponse(1L, "Peripherals"));
    }

    @Test
    void getOrderUsesTheAdminRouteAndForwardsTheCallerToken() {
        // Arrange
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(Jwt.withTokenValue("the-raw-token").header("alg", "RS256")
                        .subject("sub-ana").build(), List.of()));
        server.expect(requestTo("http://shop/api/admin/orders/7"))
                .andExpect(header("Authorization", "Bearer the-raw-token"))
                .andRespond(withSuccess("""
                        {"id":7,"status":"NEW","total":10.00,"createdAt":"2026-11-02T09:30:00Z",
                        "customerEmail":"ana@example.com","items":[]}
                        """, MediaType.APPLICATION_JSON));

        // Act
        OrderResponse order = client.getOrder(7L);

        // Assert
        assertThat(order.customerEmail()).isEqualTo("ana@example.com");
    }

    @Test
    void forwardsTheRequestIdOfTheCurrentRequest() {
        // Arrange
        MDC.put("requestId", "req-123");
        server.expect(requestTo("http://shop/api/categories"))
                .andExpect(header("X-Request-Id", "req-123"))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));

        // Act
        List<CategoryResponse> categories = client.listCategories();

        // Assert
        assertThat(categories).isEmpty();
        server.verify();
    }

    @Test
    void sendsNoRequestIdHeaderOutsideARequest() {
        // Arrange
        server.expect(requestTo("http://shop/api/categories"))
                .andExpect(headerDoesNotExist("X-Request-Id"))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));

        // Act
        List<CategoryResponse> categories = client.listCategories();

        // Assert
        assertThat(categories).isEmpty();
        server.verify();
    }

    @Test
    void notFoundBecomesShopApiExceptionWithProblemDetail() {
        // Arrange
        server.expect(requestTo("http://shop/api/products/99"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND)
                        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                        .body("{\"status\":404,\"title\":\"Not Found\",\"detail\":\"Product with id 99 was not found\"}"));

        // Act + Assert
        assertThatThrownBy(() -> client.getProduct(99L))
                .isInstanceOfSatisfying(ShopApiException.class, exception -> {
                    assertThat(exception.getStatus()).isEqualTo(404);
                    assertThat(exception.getMessage()).isEqualTo("Product with id 99 was not found");
                });
    }
}
