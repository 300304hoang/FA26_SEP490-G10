package com.jeps.modules.admin.repository;

import com.jeps.modules.admin.entity.AdminUser;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface AdminUserRepository extends JpaRepository<AdminUser, Long>, JpaSpecificationExecutor<AdminUser> {

    boolean existsByUsernameIgnoreCaseAndUserIdNot(String username, Long userId);

    boolean existsByEmailIgnoreCaseAndUserIdNot(String email, Long userId);
}
