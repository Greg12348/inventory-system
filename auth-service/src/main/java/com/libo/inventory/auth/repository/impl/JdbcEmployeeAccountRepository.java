package com.libo.inventory.auth.repository.impl;

import com.libo.inventory.auth.enums.EmployeeRole;
import com.libo.inventory.auth.model.EmployeeAccount;
import com.libo.inventory.auth.repository.EmployeeAccountRepository;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
@Profile("dev | test")
public class JdbcEmployeeAccountRepository implements EmployeeAccountRepository {
    private final JdbcTemplate jdbc;

    public JdbcEmployeeAccountRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<EmployeeAccount> findByUsername(String username) {
        return jdbc.query("""
                SELECT username, employee_id, role_name, store_id, password_hash
                FROM employee_accounts WHERE username = ? AND enabled = TRUE
                """, (rs, row) -> new EmployeeAccount(rs.getString("username"), rs.getLong("employee_id"),
                EmployeeRole.valueOf(rs.getString("role_name")), rs.getLong("store_id"),
                rs.getString("password_hash")), username).stream()
                .filter(account -> account.getUsername().equals(username)).findFirst();
    }
}
