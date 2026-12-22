// Run with mongosh against the Submission MongoDB instance before seeding templates.
(() => {
    const submission = db.getSiblingDB("submission");
    const existing = new Set(submission.getCollectionNames());
    for (const name of ["adjustment_templates", "adjustment_details"]) {
        if (!existing.has(name)) {
            submission.createCollection(name);
        }
    }

    const templates = submission.getCollection("adjustment_templates");
    templates.createIndex(
        { requestType: 1, version: 1 },
        { name: "uq_template_type_version", unique: true }
    );
    // Retired versions remain available for historical requests.
    templates.createIndex(
        { requestType: 1 },
        {
            name: "uq_active_template_type",
            unique: true,
            partialFilterExpression: { active: true }
        }
    );

    // adjustment_details._id is the MySQL request UUID as a string.
    // MongoDB's built-in unique _id index covers lookup and duplicate inserts.
})();
