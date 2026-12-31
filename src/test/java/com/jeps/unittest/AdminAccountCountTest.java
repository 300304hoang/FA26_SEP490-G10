package com.jeps.unittest;

import com.jeps.common.constants.RoleEnum;
import com.jeps.modules.admin.dto.UserUpdateRequest;
import com.jeps.modules.admin.entity.AdminUser;
import com.jeps.modules.admin.repository.AdminSystemLogRepository;
import com.jeps.modules.admin.repository.AdminUserRepository;
import com.jeps.modules.admin.service.AdminService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest(properties = "spring.sql.init.mode=never")
@ActiveProfiles("test")
class AdminAccountCountTest {
    @Configuration
    @EntityScan(basePackageClasses = AdminUser.class)
    @EnableJpaRepositories(basePackageClasses = AdminUserRepository.class)
    static class Config {}

    @Autowired AdminUserRepository users;

    @Autowired AdminSystemLogRepository logs;

    @Test
    void blockedStatusTakesPrecedenceOverUnverifiedEmail() {
        add(1, "first", "INACTIVE", "UNVERIFIED");
        add(2, "second", "UNVERIFIED", "LOCKED");
        assertThat(users.findAll()).extracting(AdminUser::getStatusLabel)
                .containsExactly("INACTIVE", "INACTIVE");
    }

    @Test
    void savingActiveDoesNotVerifyEmailInEitherColumn() {
        AdminService service = new AdminService(users, logs);
        add(1, "first", "ACTIVE", "UNVERIFIED");
        add(2, "second", "UNVERIFIED", "ACTIVE");
        var request = new UserUpdateRequest();
        request.setRole(RoleEnum.LEARNER);
        request.setAccountStatus("ACTIVE");
        for (long id : new long[]{1, 2}) {
            service.updateUser(id, request, "127.0.0.1");
            assertThat(service.getUser(id).getStatusLabel()).isEqualTo("Chưa xác minh email");
        }
        assertThat(service.getActiveUsers()).isZero();
    }

    @Test
    void countsMatchVisibleAccountsAcrossBothStatusColumns() {
        AdminService service = new AdminService(users, null);
        add(1, "student", null, "ACTIVE");
        add(2, "payment-test", "ACTIVE", "ACTIVE");
        long id = 3;
        for (String status : new String[]{"UNVERIFIED", "DISABLED", "LOCKED", "INACTIVE", " banned "}) {
            add(id, "a" + id, status, "ACTIVE");
            id++;
            add(id, "b" + id, "ACTIVE", status);
            id++;
        }
        assertThat(service.getTotalUsers()).isEqualTo(11);
        assertThat(service.getActiveUsers()).isOne();
        assertThat(service.getInactiveUsers()).isEqualTo(10);
        assertThat(service.searchUsers(null, null, "ACTIVE", Pageable.unpaged()).getContent())
                .extracting(AdminUser::getId).containsExactly(1L);
        assertThat(service.searchUsers(null, null, "INACTIVE", Pageable.unpaged()).getContent())
                .hasSize(10).noneMatch(AdminUser::isActive);
    }

    private void add(long id, String name, String account, String legacy) {
        AdminUser user = new AdminUser();
        user.setId(id);
        user.setUsername(name);
        user.setFullName(name);
        user.setEmail(name + "@example.test");
        user.setRole("LEARNER");
        user.setAccountStatus(account);
        user.setLegacyStatus(legacy);
        users.save(user);
    }
}
