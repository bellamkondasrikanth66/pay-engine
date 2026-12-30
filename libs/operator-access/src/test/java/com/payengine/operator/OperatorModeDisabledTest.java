package com.payengine.operator;

import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** No property is set, as in a service that nobody configured for operators. */
@SpringBootTest(classes = OperatorAccessTest.TestApplication.class)
@AutoConfigureMockMvc
class OperatorModeDisabledTest {

    @Autowired
    private MockMvc mvc;

    @Test
    void everythingIsRefusedByDefault() throws Exception {
        for (String credentials : new String[] {":", "alex:" + OperatorAccessTest.PASSWORD}) {
            MockHttpServletResponse response = mvc.perform(post("/protected")
                    .header("Authorization", OperatorAccessTest.basic(credentials))).andReturn().getResponse();

            assertThat(response.getStatus()).isEqualTo(403);
            assertThat(response.getContentAsString()).contains("OPERATOR_MODE_DISABLED");
        }
    }
}
