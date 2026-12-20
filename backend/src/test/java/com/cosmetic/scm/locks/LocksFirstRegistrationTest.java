package com.cosmetic.scm.locks;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.persistence.EntityManagerFactory;

import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class LocksFirstRegistrationTest {
    @Test
    void sessionFactoryUsesInspector(@Autowired EntityManagerFactory emf) {
        var options = emf.unwrap(SessionFactoryImplementor.class).getSessionFactoryOptions();
        assertThat(options.getStatementInspector()).isInstanceOf(LocksFirstStatementInspector.class);
    }
}
