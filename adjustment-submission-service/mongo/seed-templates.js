// Run with mongosh after init-submission.js. Seed only previously unknown types.
(() => {
    const templates = db.getSiblingDB("submission").getCollection("adjustment_templates");
    const definitions = [
        {
            requestType: "COMMON",
            displayName: "Common fields",
            // The selected store and request type are supplied by the surrounding form.
            fields: [
                { name: "productId", label: "Product ID", type: "NUMBER", required: true, integer: true, min: 1 },
                { name: "quantity", label: "Quantity", type: "NUMBER", required: true, integer: true, min: 1 },
                { name: "description", label: "Description", type: "STRING", required: true, maxLength: 500 }
            ]
        },
        {
            requestType: "DAMAGE",
            displayName: "Damage",
            fields: [
                { name: "damageType", label: "Damage type", type: "STRING", required: true },
                { name: "severity", label: "Severity", type: "ENUM", required: true, options: ["LOW", "MEDIUM", "HIGH"] },
                { name: "damageLocation", label: "Damage location", type: "STRING", required: true },
                { name: "repairable", label: "Repairable", type: "BOOLEAN", required: false }
            ]
        },
        {
            requestType: "EXPIRED",
            displayName: "Expired",
            fields: [
                { name: "batchNumber", label: "Batch number", type: "STRING", required: true },
                { name: "expirationDate", label: "Expiration date", type: "DATE", required: true },
                { name: "supplier", label: "Supplier", type: "STRING", required: true },
                { name: "receivedDate", label: "Received date", type: "DATE", required: false }
            ]
        },
        {
            requestType: "THEFT",
            displayName: "Theft",
            fields: [
                { name: "policeReportNumber", label: "Police report number", type: "STRING", required: false },
                { name: "incidentTime", label: "Incident time", type: "DATETIME", required: true },
                { name: "witnesses", label: "Witnesses", type: "ARRAY", itemType: "STRING", required: false },
                { name: "investigationStatus", label: "Investigation status", type: "ENUM", required: true, options: ["OPEN", "CLOSED"] }
            ]
        }
    ];

    for (const definition of definitions) {
        const { requestType } = definition;
        // Never reactivate retired templates or introduce V1 when a later version exists.
        templates.updateOne(
            { requestType },
            { $setOnInsert: { ...definition, _id: requestType + "_V1", version: 1, active: true } },
            { upsert: true }
        );
    }
})();
