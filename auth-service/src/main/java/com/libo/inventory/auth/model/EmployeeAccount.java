package com.libo.inventory.auth.model;

import com.libo.inventory.auth.enums.EmployeeRole;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 模拟账户快照，不生成包含密码哈希的 toString。 */
@Getter
@RequiredArgsConstructor
public class EmployeeAccount {
    private final String username;
    private final Long employeeId;
    private final EmployeeRole role;
    private final Long storeId;
    private final String passwordHash;
}
