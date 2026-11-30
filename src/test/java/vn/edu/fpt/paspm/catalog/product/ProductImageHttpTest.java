package vn.edu.fpt.paspm.catalog.product;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.UUID;

import javax.imageio.ImageIO;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.fpt.paspm.auth.AuthService;
import vn.edu.fpt.paspm.user.UserRepository;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:productimages;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=", "spring.flyway.enabled=true",
        "paspm.jwt-secret=01234567890123456789012345678901", "paspm.otp-secret=01234567890123456789012345678901",
        "paspm.bootstrap-email=", "paspm.bootstrap-password=",
        "paspm.media.root=${java.io.tmpdir}/paspm-product-images-http",
        "paspm.avatar.directory=${java.io.tmpdir}/paspm-product-images-http/avatars"})
@AutoConfigureMockMvc
class ProductImageHttpTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired AuthService auth;
    @Autowired ObjectMapper json;
    @Autowired TransactionTemplate transactions;
    @LocalServerPort int port;

    private int store;
    private int id;
    private String admin;

    @BeforeEach
    void setUp() throws Exception {
        store = createStore();
        admin = token("STORE_ADMIN", store);
        id = json.readTree(mvc.perform(post("/api/products").header("Authorization", admin)
                        .contentType("application/json").content(product(null))).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString()).path("id").asInt();
    }

    @Test
    void uploadsBothFormatsAndServesOnlyTheCurrentFile() throws Exception {
        byte[] png = image("png", 8);
        String first = imageUrl(upload(admin, png));
        assertTrue(first.matches("/api/public/products/" + id + "/images/[a-f0-9-]{36}\\.png"));
        mvc.perform(get(first)).andExpect(status().isOk()).andExpect(content().bytes(png))
                .andExpect(content().contentType("image/png")).andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Cache-Control", "public, max-age=31536000, immutable"));
        mvc.perform(post(first)).andExpect(status().isUnauthorized());
        String slug = jdbc.queryForObject("SELECT slug FROM store WHERE store_id=?", String.class, store);
        mvc.perform(get("/api/storefront/{slug}/products/{id}", slug, id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.imageUrl").value(first));
        jdbc.update("UPDATE product SET status='INACTIVE' WHERE product_id=?", id);
        mvc.perform(get(first)).andExpect(status().isOk());
        mvc.perform(get("/api/storefront/{slug}/products/{id}", slug, id)).andExpect(status().isNotFound());
        mvc.perform(put("/api/products/{id}", id).header("Authorization", admin)
                        .contentType("application/json").content(product(first)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.imageUrl").value(first));
        byte[] jpeg = image("jpg", 8);
        String second = imageUrl(upload(admin, jpeg));
        assertTrue(second.endsWith(".jpg"));
        assertNotEquals(first, second);
        mvc.perform(get(first)).andExpect(status().isNotFound());
        assertFalse(Files.exists(file(first)));
        mvc.perform(get(second)).andExpect(status().isOk()).andExpect(content().bytes(jpeg))
                .andExpect(content().contentType("image/jpeg"));
        deleteImage(admin).andExpect(status().isOk()).andExpect(jsonPath("$.imageUrl").value(nullValue()));
        mvc.perform(get(second)).andExpect(status().isNotFound());
        assertFalse(Files.exists(file(second)));
        deleteImage(admin).andExpect(status().isOk()).andExpect(jsonPath("$.imageUrl").value(nullValue()));
    }

    @Test
    void externalUrlReplacementClearsUploadAndRefusesAnUnownedRelativeUrl() throws Exception {
        String url = imageUrl(upload(admin, image("png", 8)));
        mvc.perform(put("/api/products/{id}", id).header("Authorization", admin)
                        .contentType("application/json").content(product(url.replaceFirst("/products/\\d+/", "/products/99999/"))))
                .andExpect(status().isBadRequest());
        String external = "https://images.example.test/product.jpg";
        mvc.perform(put("/api/products/{id}", id).header("Authorization", admin)
                        .contentType("application/json").content(product(external)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.imageUrl").value(external));
        mvc.perform(get(url)).andExpect(status().isNotFound());
        assertFalse(Files.exists(file(url)));
        deleteImage(admin).andExpect(status().isOk()).andExpect(jsonPath("$.imageUrl").value(nullValue()));
    }

    @Test
    void roleStoreInactiveAndSoftDeleteChecksMatchExistingCatalog() throws Exception {
        byte[] png = image("png", 8);
        String url = imageUrl(upload(admin, png));
        String merch = token("MERCHANDISER", store), other = token("STORE_ADMIN", createStore());
        upload(null, png).andExpect(status().isUnauthorized());
        deleteImage(null).andExpect(status().isUnauthorized());
        for (String bearer : new String[]{merch, token("SYSTEM_ADMIN", null), token("END_CUSTOMER", null)}) {
            upload(bearer, png).andExpect(status().isForbidden());
            deleteImage(bearer).andExpect(status().isForbidden());
        }
        upload(other, png).andExpect(status().isNotFound());
        deleteImage(other).andExpect(status().isNotFound());
        mvc.perform(get("/api/products/{id}", id).header("Authorization", merch))
                .andExpect(status().isOk()).andExpect(jsonPath("$.imageUrl").value(url));
        jdbc.update("UPDATE store SET status='INACTIVE' WHERE store_id=?", store);
        mvc.perform(get(url)).andExpect(status().isNotFound());
        upload(admin, png).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("STORE_INACTIVE"));
        deleteImage(admin).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("STORE_INACTIVE"));
        jdbc.update("UPDATE store SET status='ACTIVE' WHERE store_id=?", store);
        mvc.perform(delete("/api/products/{id}", id).header("Authorization", admin)).andExpect(status().isNoContent());
        mvc.perform(get(url)).andExpect(status().isNotFound());
        upload(admin, png).andExpect(status().isNotFound());
        deleteImage(admin).andExpect(status().isNotFound());
    }

    @Test
    void validatesTheBytesDimensionsAndTwoMiBBoundary() throws Exception {
        byte[] png = image("png", 8);
        for (byte[] invalid : new byte[][]{new byte[0], new byte[]{1, 2, 3}, Arrays.copyOf(png, 25), image("png", 4001)}) {
            upload(admin, invalid).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").isString());
        }
        mvc.perform(multipart("/api/products/{id}/image", id).header("Authorization", admin))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value(containsString("required")));
        upload(admin, Arrays.copyOf(png, 2 * 1024 * 1024)).andExpect(status().isOk());
        upload(admin, Arrays.copyOf(png, 2 * 1024 * 1024 + 1))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value(containsString("2097152")));
    }

    @Test
    void oversizedMultipartRejectedByServletStillReturns400ForProductOnly() throws Exception {
        var body = new ByteArrayOutputStream();
        body.writeBytes(("--paspm\r\nContent-Disposition: form-data; name=\"file\"; filename=\"image.png\"\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII));
        body.writeBytes(new byte[5 * 1024 * 1024 + 1]);
        body.writeBytes("\r\n--paspm--\r\n".getBytes(StandardCharsets.US_ASCII));
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/products/" + id + "/image"))
                .header("Authorization", admin).header("Content-Type", "multipart/form-data; boundary=paspm")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())).build();
        var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(400, response.statusCode());
        assertTrue(json.readTree(response.body()).path("error").asText().contains("2097152"));
    }

    @Test
    void rollbackKeepsOriginalFileAndRemovesTheUncommittedReplacement() throws Exception {
        String first = imageUrl(upload(admin, image("png", 8)));
        String[] replacement = new String[1];
        transactions.executeWithoutResult(transaction -> {
            try {
                replacement[0] = imageUrl(upload(admin, image("png", 9)));
                assertTrue(Files.exists(file(replacement[0])));
                transaction.setRollbackOnly();
            } catch (Exception e) { throw new AssertionError(e); }
        });
        assertFalse(Files.exists(file(replacement[0])));
        mvc.perform(get(first)).andExpect(status().isOk());
        mvc.perform(get(replacement[0])).andExpect(status().isNotFound());
    }

    private ResultActions upload(String bearer, byte[] bytes) throws Exception {
        var request = multipart("/api/products/{id}/image", id)
                .file(new MockMultipartFile("file", "../../ignored.svg", "application/octet-stream", bytes));
        if (bearer != null) request.header("Authorization", bearer);
        return mvc.perform(request);
    }

    private ResultActions deleteImage(String bearer) throws Exception {
        var request = delete("/api/products/{id}/image", id);
        if (bearer != null) request.header("Authorization", bearer);
        return mvc.perform(request);
    }

    private String imageUrl(ResultActions result) throws Exception {
        return json.readTree(result.andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                .path("imageUrl").asText();
    }

    private Path file(String url) {
        return Path.of(System.getProperty("java.io.tmpdir"), "paspm-product-images-http", "products",
                Integer.toString(id), url.substring(url.lastIndexOf('/') + 1));
    }

    private String product(String url) throws Exception {
        var value = json.createObjectNode().put("name", "Image fixture").put("unit", "unit")
                .put("requiresExpiry", false).put("sellingPrice", 5).put("costPrice", 3).put("status", "ACTIVE");
        value.put("imageUrl", url);
        return json.writeValueAsString(value);
    }

    private int createStore() {
        String slug = "test-" + UUID.randomUUID();
        jdbc.update("INSERT INTO store(name,slug) VALUES (?,?)", slug, slug);
        return jdbc.queryForObject("SELECT store_id FROM store WHERE slug=?", Integer.class, slug);
    }

    private String token(String role, Integer scope) {
        var user = users.createPendingUser("Image test", UUID.randomUUID() + "@example.test", role, scope, null, null);
        jdbc.update("UPDATE app_user SET status='ACTIVE',email_verified_at=CURRENT_TIMESTAMP WHERE user_id=?", user.id());
        return "Bearer " + auth.token(users.findById(user.id())).accessToken();
    }

    private static byte[] image(String format, int width) throws Exception {
        var out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width, 8, BufferedImage.TYPE_INT_RGB), format, out);
        return out.toByteArray();
    }
}
