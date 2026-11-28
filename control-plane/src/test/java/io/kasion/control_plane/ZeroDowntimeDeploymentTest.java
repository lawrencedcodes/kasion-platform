package io.kasion.control_plane;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
public class ZeroDowntimeDeploymentTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    private final String SAMPLE_APP_REPO_URL = "https://github.com/lawrencedcodes/sample-spring-boot-app.git";

    @Test
    void testZeroDowntimeDeployment() throws Exception {
        // 1. Initial Deployment
        MvcResult deployResult = mockMvc.perform(post("/api/v1/deploy")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("repoUrl", SAMPLE_APP_REPO_URL))))
                .andExpect(status().isOk())
                .andReturn();

        Map<String, String> deployResponse = objectMapper.readValue(deployResult.getResponse().getContentAsString(), Map.class);
        String initialDeploymentId = deployResponse.get("deploymentId");

        // Wait for the initial deployment to be live
        waitForDeployment(initialDeploymentId);

        // 2. Check that the app is responding
        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost"))
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode());

        // 3. Trigger a new deployment (v2)
        // In a real scenario, this would be a new commit, but for the test, we redeploy the same code
        MvcResult redeployResult = mockMvc.perform(post("/api/v1/deploy")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("repoUrl", SAMPLE_APP_REPO_URL))))
                .andExpect(status().isOk())
                .andReturn();

        Map<String, String> redeployResponse = objectMapper.readValue(redeployResult.getResponse().getContentAsString(), Map.class);
        String redeploymentId = redeployResponse.get("deploymentId");

        // 4. Continuously check the app while the new version deploys
        boolean stillUp = true;
        while (!isDeploymentLive(redeploymentId)) {
            try {
                HttpResponse<String> duringDeployResponse = client.send(request, HttpResponse.BodyHandlers.ofString());
                if (duringDeployResponse.statusCode() != 200) {
                    stillUp = false;
                    break;
                }
                Thread.sleep(1000);
            } catch (Exception e) {
                stillUp = false;
                break;
            }
        }

        assertEquals(true, stillUp, "Application should remain available during deployment");

        // 5. Final check to ensure the new version is live
        waitForDeployment(redeploymentId);
        HttpResponse<String> finalResponse = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, finalResponse.statusCode());
    }

    private void waitForDeployment(String deploymentId) throws Exception {
        long startTime = System.currentTimeMillis();
        long timeout = 300 * 1000; // 5 minutes
        while (System.currentTimeMillis() - startTime < timeout) {
            if (isDeploymentLive(deploymentId)) {
                return;
            }
            Thread.sleep(5000);
        }
        throw new RuntimeException("Deployment timed out");
    }

    private boolean isDeploymentLive(String deploymentId) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/deployments/" + deploymentId))
                .andReturn();
        if (result.getResponse().getStatus() != 200) {
            return false;
        }
        Map<String, String> response = objectMapper.readValue(result.getResponse().getContentAsString(), Map.class);
        return "LIVE".equals(response.get("status"));
    }
}
