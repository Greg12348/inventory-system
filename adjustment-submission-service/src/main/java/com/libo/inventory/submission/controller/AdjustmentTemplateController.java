package com.libo.inventory.submission.controller;

import com.libo.inventory.submission.dto.AdjustmentTemplateResponse;
import com.libo.inventory.submission.service.AdjustmentTemplateService;
import com.libo.inventory.submission.service.MergedTemplate;
import com.libo.inventory.submission.service.AdjustmentTemplateService.AvailableType;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@RestController
@Profile("mongo")
@RequestMapping("/api/adjustment-templates")
@RequiredArgsConstructor
public class AdjustmentTemplateController {
    private final AdjustmentTemplateService templates;

    @GetMapping
    public List<AvailableType> getAvailableTypes() {
        return templates.getAvailableTypes();
    }

    @GetMapping("/{requestType}")
    public AdjustmentTemplateResponse getTemplate(@PathVariable("requestType") String requestType) {
        var specific = templates.getActiveTemplate(requestType)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No active adjustment template"));
        var common = templates.getCommonTemplate()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Common template unavailable"));
        try {
            var merged = new MergedTemplate(common, specific);
            return new AdjustmentTemplateResponse(merged.specific().requestType(), merged.common().version(),
                    merged.specific().version(), merged.common().fields(), merged.specific().fields());
        } catch (MergedTemplate.DuplicateFieldException conflict) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Conflicting template fields", conflict);
        }
    }
}
