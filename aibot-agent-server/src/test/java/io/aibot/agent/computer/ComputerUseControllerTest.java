package io.aibot.agent.computer;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class ComputerUseControllerTest {
    @Autowired MockMvc mvc;

    @Test
    void computerPermissionsAreOptInAndCanBeRevoked() throws Exception {
        mvc.perform(get("/api/v1/computer"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.enabled").value(false))
            .andExpect(jsonPath("$.screenCaptureEnabled").value(false))
            .andExpect(jsonPath("$.inputControlEnabled").value(false))
            .andExpect(jsonPath("$.approvalMode").value("ask"));

        mvc.perform(put("/api/v1/computer")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":true,\"screenCaptureEnabled\":true,\"inputControlEnabled\":true,\"approvalMode\":\"ask\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.enabled").value(true))
            .andExpect(jsonPath("$.screenCaptureEnabled").value(true))
            .andExpect(jsonPath("$.inputControlEnabled").value(true));

        mvc.perform(put("/api/v1/computer")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":false,\"screenCaptureEnabled\":false,\"inputControlEnabled\":false,\"approvalMode\":\"ask\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.enabled").value(false))
            .andExpect(jsonPath("$.screenCaptureEnabled").value(false))
            .andExpect(jsonPath("$.inputControlEnabled").value(false));
    }
}
