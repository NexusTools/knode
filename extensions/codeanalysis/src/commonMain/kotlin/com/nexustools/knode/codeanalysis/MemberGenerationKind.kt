package com.nexustools.knode.codeanalysis

/**
 * Code generation action kinds supported by [CodeRefactoringService.generateMembers].
 */
enum class MemberGenerationKind {
    GETTER,
    SETTER,
    CONSTRUCTOR,
    OVERRIDE_MEMBERS
}
