package br.com.pavanello.prehospitalar;

import java.sql.Connection;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class PreHospitalarApiApplicationTests {

	@Autowired
	private DataSource dataSource;

	@Autowired
	private Flyway flyway;

	@Test
	void connectsToPostgresqlAndValidatesMigrations() throws Exception {
		try (Connection connection = dataSource.getConnection()) {
			assertTrue(connection.isValid(5));
			assertEquals(
					"PostgreSQL",
					connection.getMetaData().getDatabaseProductName()
			);
		}

		assertTrue(flyway.validateWithResult().validationSuccessful);
	}
}
