package cn.labmanager.security;

import cn.labmanager.catalog.StudentNumberService;
import cn.labmanager.persistence.entity.UserAccount;
import cn.labmanager.persistence.mapper.UserAccountMapper;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class BootstrapAdministrator implements CommandLineRunner {
    private final UserAccountMapper users;
    private final PasswordEncoder passwords;
    private final StudentNumberService studentNumbers;
    private final String username;
    private final String password;

    public BootstrapAdministrator(
            UserAccountMapper users,
            PasswordEncoder passwords,
            StudentNumberService studentNumbers,
            @Value("${app.bootstrap-username}") String username,
            @Value("${app.bootstrap-password}") String password) {
        this.users = users;
        this.passwords = passwords;
        this.studentNumbers = studentNumbers;
        this.username = username;
        this.password = password;
    }

    @Override
    @Transactional
    public void run(String... args) {
        if (users.selectCount(
                        new LambdaQueryWrapper<UserAccount>().eq(UserAccount::getRole, "admin"))
                > 0) return;
        if (password.length() < 10)
            throw new IllegalStateException("首次启动需要通过 ADMIN_PASSWORD 设置至少 10 位管理员密码");
        UserAccount administrator = new UserAccount();
        administrator.setUsername(username.trim());
        administrator.setPasswordHash(passwords.encode(password));
        administrator.setDisplayName("管理员");
        administrator.setRole("admin");
        administrator.setStatus("active");
        administrator.setCanManageSupport(1);
        studentNumbers.reserveStaffUsername(administrator.getUsername());
        users.insert(administrator);
    }
}
