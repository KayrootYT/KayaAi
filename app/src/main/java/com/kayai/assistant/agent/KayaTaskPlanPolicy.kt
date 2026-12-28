package com.kayai.assistant.agent

/**
 * Validates task DAGs before any worker starts. Invalid dependencies and cycles
 * fail closed instead of silently running steps in an unsafe order.
 */
object KayaTaskPlanPolicy {
    const val MAX_STEPS = 32
    const val MAX_TASK_CHARS = 2_000

    data class Validation(val valid: Boolean, val errors: List<String>, val layers: List<List<KayaAgentStep>>) {
        fun requireValid(): List<List<KayaAgentStep>> {
            require(valid) { errors.joinToString("; ") }
            return layers
        }
    }

    fun validate(plan: KayaTaskPlan): Validation {
        val errors = mutableListOf<String>()
        if (plan.task.isBlank()) errors += "Task is blank"
        if (plan.task.length > MAX_TASK_CHARS) errors += "Task exceeds $MAX_TASK_CHARS characters"
        if (plan.steps.isEmpty()) errors += "Plan has no steps"
        if (plan.steps.size > MAX_STEPS) errors += "Plan exceeds $MAX_STEPS steps"

        val ids = plan.steps.map { it.id }
        if (ids.any { it.isBlank() }) errors += "Step ID is blank"
        if (ids.distinct().size != ids.size) errors += "Step IDs must be unique"
        val byId = plan.steps.associateBy { it.id }

        plan.steps.forEach { step ->
            if (step.dependsOn.distinct().size != step.dependsOn.size) {
                errors += "Step ${step.id} contains duplicate dependencies"
            }
            step.dependsOn.forEach { dependency ->
                if (dependency == step.id) errors += "Step ${step.id} depends on itself"
                else if (dependency !in byId) errors += "Step ${step.id} has missing dependency $dependency"
            }
        }
        if (errors.isNotEmpty()) return Validation(false, errors.distinct(), emptyList())

        val remaining = plan.steps.associate { it.id to it.dependsOn.toMutableSet() }.toMutableMap()
        val completed = mutableSetOf<String>()
        val layers = mutableListOf<List<KayaAgentStep>>()
        while (remaining.isNotEmpty()) {
            val readyIds = plan.steps.map { it.id }.filter { id ->
                id in remaining && remaining.getValue(id).all { it in completed }
            }
            if (readyIds.isEmpty()) {
                errors += "Plan contains a dependency cycle"
                return Validation(false, errors, emptyList())
            }
            layers += readyIds.mapNotNull(byId::get)
            completed += readyIds
            readyIds.forEach { remaining.remove(it) }
        }
        return Validation(true, emptyList(), layers)
    }

    /** Rebuilds only unfinished work; completed prerequisites are removed from dependencies. */
    fun replan(plan: KayaTaskPlan, completedStepIds: Set<String>): KayaTaskPlan {
        val validation = validate(plan)
        require(validation.valid) { validation.errors.joinToString("; ") }
        val knownIds = plan.steps.map { it.id }.toSet()
        require(completedStepIds.all { it in knownIds }) { "Unknown completed step ID" }
        val remaining = plan.steps.filterNot { it.id in completedStepIds }.map { step ->
            step.copy(dependsOn = step.dependsOn.filterNot { it in completedStepIds })
        }
        val replanned = KayaTaskPlan(plan.task, remaining)
        val nextValidation = validate(replanned)
        require(nextValidation.valid) { nextValidation.errors.joinToString("; ") }
        return replanned
    }
}
