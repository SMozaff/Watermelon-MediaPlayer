package com.watermelon.mediatools.job

/**
 * Phase 1 moved the evidence types into the shared engine contract so a backend-independent
 * [com.watermelon.mediatools.engine.MediaEngineResult] can carry them.
 *
 * These aliases keep the Phase 0 job-facing vocabulary (`MediaTransformEvidence`,
 * `MediaConversionClassification`) source-compatible for existing callers and tests without
 * duplicating the types.
 */
typealias MediaTransformEvidence = com.watermelon.mediatools.engine.MediaTransformEvidence
typealias MediaConversionClassification = com.watermelon.mediatools.engine.MediaConversionClassification
typealias MediaFailureCategory = com.watermelon.mediatools.engine.MediaFailureCategory
typealias MediaProcessingException = com.watermelon.mediatools.engine.MediaProcessingException
