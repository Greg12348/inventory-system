USE auth;
INSERT INTO service_client_scopes (service_client_id, scope)
SELECT id, 'submission.operations.read' FROM service_clients c
WHERE client_id='approval-service' AND NOT EXISTS (
    SELECT 1 FROM service_client_scopes s WHERE s.service_client_id=c.id AND scope='submission.operations.read'
);

-- Optional administrator clients. Set @admin_hash and @invalidator_hash to distinct
-- PasswordEncoder hashes in the current session before running this section.
INSERT INTO service_clients (client_id, client_secret_hash, display_name, enabled)
SELECT 'approval-admin', @admin_hash, 'Approval operator', TRUE
WHERE LENGTH(@admin_hash)>40 AND @admin_hash<>@invalidator_hash
AND NOT EXISTS (SELECT 1 FROM service_clients WHERE client_id='approval-admin');
INSERT INTO service_clients (client_id, client_secret_hash, display_name, enabled)
SELECT 'approval-invalidator', @invalidator_hash, 'Approval invalidation', TRUE
WHERE LENGTH(@invalidator_hash)>40 AND @admin_hash<>@invalidator_hash
AND NOT EXISTS (SELECT 1 FROM service_clients WHERE client_id='approval-invalidator');
INSERT INTO service_client_scopes (service_client_id, scope)
SELECT id, IF(client_id='approval-admin','approval.operations.invalidate','submission.operations.invalidate')
FROM service_clients c WHERE client_id IN ('approval-admin','approval-invalidator')
AND NOT EXISTS (SELECT 1 FROM service_client_scopes s WHERE s.service_client_id=c.id);
