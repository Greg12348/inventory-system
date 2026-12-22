package com.libo.inventory.auth.repository;

import com.libo.inventory.auth.model.EmployeeAccount;

import java.util.Optional;

/** 账户查询边界，模拟实现不需要员工数据库。 */
public interface EmployeeAccountRepository {
    Optional<EmployeeAccount> findByUsername(String username);
}
