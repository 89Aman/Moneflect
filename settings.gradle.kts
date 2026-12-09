rootProject.name = "money-tracker-part2"

include(":part2:contracts")

// Register peer Part 2 subprojects automatically once their directories exist
// (Gradle 9 rejects including project paths whose directories do not yet exist).
listOf(
    ":part2:reconciliation" to "part2/reconciliation",
    ":part2:connectors" to "part2/connectors",
    ":part2:local-ai" to "part2/local-ai",
).forEach { (projectPath, dirPath) ->
    if (file(dirPath).isDirectory) {
        include(projectPath)
    }
}
