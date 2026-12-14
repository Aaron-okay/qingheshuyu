package cn.labmanager.catalog;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

@Component
public class StudentNumberMigration implements CommandLineRunner {
    private static final Logger LOGGER = LoggerFactory.getLogger(StudentNumberMigration.class);
    private final StudentNumberService numbers;

    public StudentNumberMigration(StudentNumberService numbers) {
        this.numbers = numbers;
    }

    @Override
    public void run(String... args) {
        int count = numbers.migrateLegacyNumbers();
        if (count > 0)
            LOGGER.info("Converted {} legacy student numbers; internal IDs retained", count);
    }
}
