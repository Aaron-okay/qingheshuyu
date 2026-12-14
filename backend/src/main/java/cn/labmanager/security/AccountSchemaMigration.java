package cn.labmanager.security;

import cn.labmanager.persistence.Database;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class AccountSchemaMigration implements CommandLineRunner {
  private final Database database;

  public AccountSchemaMigration(Database database) {
    this.database = database;
  }

  @Override
  public void run(String... args) {
    if (database.count(
            "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE()"
                + " AND table_name='users' AND column_name='must_change_password'") == 0)
      database.execute(
          "ALTER TABLE users ADD COLUMN must_change_password TINYINT UNSIGNED NOT NULL DEFAULT 0");
  }
}
