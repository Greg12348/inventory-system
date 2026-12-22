package com.libo.inventory.approval.service;

import com.libo.inventory.common.web.Pagination;
import com.libo.inventory.approval.client.SubmissionClient;
import com.libo.inventory.approval.client.SubmissionClient.DecisionResponse;
import com.libo.inventory.approval.repository.ApprovalRecordRepository;
import com.libo.inventory.approval.repository.ApprovalRecordRepository.Claim;
import com.libo.inventory.approval.repository.ApprovalRecordRepository.Operation;
import com.libo.inventory.approval.repository.ApprovalRecordRepository.Outcome;
import com.libo.inventory.approval.security.ServiceTokens;
import com.libo.inventory.approval.security.SubmissionTokenExchange;
import com.libo.inventory.common.security.identity.UserIdentity;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static com.libo.inventory.approval.security.SubmissionTokenExchange.Operation.*;

@Service
public class AdjustmentApprovalService {
    private final SubmissionTokenExchange exchange;
    private final SubmissionClient submissions;
    private final ApprovalRecordRepository records;
    private final ServiceTokens tokens;

    public AdjustmentApprovalService(SubmissionTokenExchange exchange, SubmissionClient submissions,
                                     ApprovalRecordRepository records, ServiceTokens tokens) {
        this.exchange = exchange;
        this.submissions = submissions;
        this.records = records;
        this.tokens = tokens;
    }

    public PendingResponse listPending(Jwt manager, Long storeId, int page, int size) {
        if ((storeId != null && storeId <= 0) || !Pagination.isValid(page, size)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        var result = submissions.pending(exchange.exchange(manager, PENDING), storeId, page, size);
        return new PendingResponse(manager.getSubject(), result.content(), result.page(), result.size(),
                result.totalElements(), result.totalPages());
    }

    public record PendingResponse(String principalName, List<SubmissionClient.PendingItem> items,
                                  int page, int size, long totalElements, int totalPages) {}

    public SubmissionClient.ApprovalDetail detail(Jwt manager, UUID id) {
        var detail = submissions.detail(exchange.exchange(manager, PENDING), id);
        if (!id.equals(detail.requestId()) || detail.storeId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY);
        }
        try {
            if (!UserIdentity.fromJwt(manager).hasStore(detail.storeId())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
        } catch (IllegalArgumentException invalidIdentity) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return detail;
    }

    public record Progress(UUID requestId, UUID operationId, long storeId, String processStatus, String taskStatus,
                           String decision, String status, Instant submittedAt, String rejectionDescription,
                           Instant decidedAt) {}

    private Progress progress(Operation op) {
        boolean completed = "COMPLETED".equals(op.process());
        return new Progress(op.request(), op.id(), op.store(), op.process(), op.task(), op.decision(),
                completed ? op.decision() : null, op.submittedAt(), completed ? op.reason() : null, op.decidedAt());
    }

    private long managerId(Jwt manager) {
        try {
            return UserIdentity.userIdFrom(manager);
        } catch (IllegalArgumentException invalidIdentity) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
    }

    private long store(Jwt manager) {
        try {
            return UserIdentity.singleNumericStoreId(manager);
        } catch (IllegalArgumentException invalidStore) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
    }

    private Operation get(UUID id) {
        return records.find(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    public Progress status(Jwt manager, UUID id) {
        Operation op = get(id);
        if (op.manager() != managerId(manager) || op.store() != store(manager)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        // Exchange rechecks the account's current role and store in Auth.
        exchange.exchange(manager, PENDING);
        return progress(op);
    }

    public Progress submit(Jwt manager, UUID request, String key, boolean approve, String description) {
        if (!approve && (description == null || description.isBlank() || description.length() > 500)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        if (key == null) {
            key = UUID.randomUUID().toString();
        }
        if (!key.matches("[A-Za-z0-9._:-]{1,128}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid Idempotency-Key");
        }
        long user = managerId(manager);
        long store = store(manager);
        String decision = approve ? "APPROVED" : "REJECTED";
        String reason = approve ? null : description.strip();
        var authorized = exchange.exchange(manager, PENDING);
        var previous = records.byKey(user, key);
        if (previous.isPresent()) {
            return replay(previous.get(), request, store, decision, reason);
        }
        var snapshot = submissions.snapshot(authorized, request);
        if (snapshot == null || !request.equals(snapshot.requestId()) || !Objects.equals(store, snapshot.storeId())
                || snapshot.submittedAt() == null || snapshot.approvalVersion() == null
                || snapshot.approvalVersion() < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY);
        }
        if (!"PENDING".equals(snapshot.status())) {
            return existing(user, key, request, store, decision, reason);
        }
        if (snapshot.employeeId() == null || snapshot.employeeId() <= 0
                || snapshot.productId() == null || snapshot.productId() <= 0
                || snapshot.quantity() == null || snapshot.quantity() <= 0
                || snapshot.requestType() == null || snapshot.requestType().isBlank()
                || snapshot.requestType().length() > 16 || snapshot.description() == null
                || snapshot.description().codePointCount(0, snapshot.description().length()) > 500) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Invalid adjustment snapshot");
        }
        var details = new ApprovalRecordRepository.AdjustmentDetails(snapshot.employeeId(),
                snapshot.productId(), snapshot.requestType(), snapshot.quantity(), snapshot.description());
        var id = UUID.randomUUID();
        try {
            records.create(id, key, request, user, store, snapshot.approvalVersion(),
                    snapshot.submittedAt(), decision, reason, details);
        } catch (DuplicateKeyException conflict) {
            return existing(user, key, request, store, decision, reason);
        } catch (DataAccessException | TransactionException uncertain) {
            // A lost COMMIT acknowledgement does not authorize a second operation.
            var saved = records.byKey(user, key);
            if (saved.isPresent()) {
                return replay(saved.get(), request, store, decision, reason);
            }
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
        try {
            var claimed = records.claim(id, Claim.FIRST, 0);
            if (claimed.isPresent()) {
                send(manager, claimed.get());
            }
            return progress(get(id));
        } catch (DataAccessException | TransactionException uncertain) {
            // The initial pair was committed. Expired leases are reconciled even if RETRY couldn't be saved.
            return new Progress(request, id, store, "PROCESSING", null, decision, null,
                    snapshot.submittedAt(), null, null);
        }
    }

    private Progress existing(long user, String key, UUID request, long store, String decision, String reason) {
        var op = records.byKey(user, key).orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT));
        return replay(op, request, store, decision, reason);
    }

    private Progress replay(Operation op, UUID request, long store, String decision, String reason) {
        if (op.store() != store) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if (!request.equals(op.request()) || !decision.equals(op.decision()) || !Objects.equals(reason, op.reason())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Idempotency key already used");
        }
        return progress(op);
    }

    private void send(Jwt manager, Operation op) {
        try {
            var token = exchange.exchange(manager, op.reason() == null ? APPROVE : DENY);
            var result = submissions.decide(token, op.request(), op.id(), op.approvalVersion(), op.reason());
            if (matches(op, result)) {
                records.finish(op, Outcome.SUCCESS, result.decidedAt(), null);
            } else {
                retry(op, "INVALID_RESPONSE");
            }
        } catch (ResponseStatusException ex) {
            // Even a conflict can belong to an earlier attempt. Read the authoritative state first.
            int status = ex.getStatusCode().value();
            if (status == 409) {
                reconcile(op, null);
            } else if (status == 403 || status == 400 || status == 404) {
                // Keep the active constraint until any earlier in-flight write has been excluded.
                records.finish(op, Outcome.MANUAL_REVIEW, null, "SEND_" + status);
            } else {
                retry(op, "SEND_" + status);
            }
        }
    }

    private boolean matches(Operation op, DecisionResponse result) {
        return op.request().equals(result.requestId()) && op.id().equals(result.operationId())
                && Objects.equals(op.manager(), result.managerId()) && Objects.equals(op.store(), result.storeId())
                && Objects.equals(op.approvalVersion(), result.approvalVersion())
                && op.decision().equals(result.status()) && Objects.equals(op.reason(), result.rejectionDescription())
                && op.submittedAt().equals(result.submittedAt()) && result.decidedAt() != null;
    }

    private void retry(Operation op, String error) {
        records.finish(op, op.retries() >= 9 ? Outcome.MANUAL_REVIEW : Outcome.RETRY, null, error);
    }

    public void check(UUID id) {
        records.claim(id, Claim.CHECK, 0).ifPresent(op -> reconcile(op, null));
    }

    private void reconcile(Operation op, Jwt resumingManager) {
        DecisionResponse result;
        try {
            result = submissions.inspect(tokens.read(), op.request(), op.id());
        } catch (ResponseStatusException ex) {
            retry(op, "CHECK_" + ex.getStatusCode().value());
            return;
        }
        if (settle(op, result)) {
            return;
        }
        // PENDING may still race an in-flight request. Only the original key and version may be resent.
        if (resumingManager == null) {
            records.finish(op, Outcome.WAITING_AUTH, null, null);
        } else {
            send(resumingManager, op);
        }
    }

    /** False only for the same pending request at the original version. */
    private boolean settle(Operation op, DecisionResponse result) {
        if (!op.request().equals(result.requestId()) || !Objects.equals(op.store(), result.storeId())
                || !op.submittedAt().equals(result.submittedAt()) || result.approvalVersion() == null
                || result.approvalVersion() < op.approvalVersion()) {
            records.finish(op, Outcome.MANUAL_REVIEW, null, "INCONSISTENT_SNAPSHOT");
        } else if (matches(op, result)) {
            records.finish(op, Outcome.SUCCESS, result.decidedAt(), null);
        } else if (op.id().equals(result.operationId())) {
            records.finish(op, Outcome.MANUAL_REVIEW, null, "DECISION_MISMATCH");
        } else if ("PENDING".equals(result.status()) && result.operationId() == null) {
            if (result.approvalVersion() == op.approvalVersion()) {
                return false;
            }
            records.finish(op, Outcome.FAILED, null, "INVALIDATED");
        } else if ("CANCELLED".equals(result.status()) || (result.operationId() != null
                && ("APPROVED".equals(result.status()) || "REJECTED".equals(result.status())))) {
            records.finish(op, Outcome.FAILED, null, "REQUEST_CLOSED");
        } else {
            records.finish(op, Outcome.MANUAL_REVIEW, null, "UNKNOWN_RESULT");
        }
        return true;
    }

    public List<Progress> resume(Jwt manager) {
        long user = managerId(manager);
        long store = store(manager);
        exchange.exchange(manager, PENDING);
        List<Progress> results = new ArrayList<>();
        for (var candidate : records.waiting(user, store)) {
            var claimed = records.claim(candidate.id(), Claim.RESUME, candidate.version());
            if (claimed.isPresent()) {
                reconcile(claimed.get(), manager);
                results.add(progress(get(candidate.id())));
            }
        }
        return results;
    }

    public Progress invalidate(UUID id) {
        var op = get(id);
        if ("COMPLETED".equals(op.process()) || "FAILED".equals(op.process())) {
            return progress(op);
        }
        var token = tokens.invalidate();
        var frozen = records.freeze(id);
        if (frozen.invalidating()) {
            DecisionResponse result;
            try {
                result = submissions.invalidate(token, frozen.request(), id, frozen.approvalVersion());
            } catch (ResponseStatusException ex) {
                // Retain the durable freeze. The administrator can repeat with the same expected version.
                return progress(get(id));
            }
            settle(frozen, result);
        }
        return progress(get(id));
    }
}
