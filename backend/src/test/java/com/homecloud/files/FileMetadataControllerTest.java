package com.homecloud.files;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class FileMetadataControllerTest {
    private final FileMetadataService files = mock(FileMetadataService.class);
    private final FileMetadataController controller = new FileMetadataController(files);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(new FileResponses()).build();

    @Test
    void rejectsNullBeforeDereferencingTheBody() {
        FileError failure = assertThrows(FileError.class,
                () -> controller.update(null, UUID.randomUUID().toString(), null));
        assertEquals(400, failure.status().value());
        assertEquals("INVALID_REQUEST", failure.code());
        verifyNoInteractions(files);
    }

    @Test
    void rejectsInvalidBodiesThroughTheHttpBoundary() throws Exception {
        for (String body : new String[] {"null", "", "[]", "42", "{}"}) {
            mvc.perform(patch("/api/v1/files/" + UUID.randomUUID()).contentType("application/json").content(body))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        }
        verifyNoInteractions(files);
    }
}
