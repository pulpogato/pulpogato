package io.github.pulpogato.buildsupport

import org.assertj.core.api.Assertions.assertThat
import org.gradle.testfixtures.ProjectBuilder
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Path

class UpdateRepositoryBranchPropertyTaskTest {
    @TempDir
    lateinit var tempDir: Path

    @ParameterizedTest
    @ValueSource(
        strings = [
            "0123456",
            "0123456789abcdef0123456789abcdef01234567",
            "abcdef0123456789abcdef0123456789abcdef01",
        ],
    )
    fun `manual updates retain full digests compatible with Renovate`(previousSha: String) {
        val project = ProjectBuilder.builder().withProjectDir(tempDir.toFile()).build()
        val task = project.tasks.create("updateSchema", UpdateRepositoryBranchPropertyTask::class.java)
        val propertiesFile = tempDir.resolve("gradle.properties").toFile()
        propertiesFile.writeText("other.property=unchanged\ngh.api.commit=$previousSha\n")
        task.propertyName.set("gh.api.commit")
        task.propertiesFile.set(propertiesFile)
        val sha = "0123456789abcdef0123456789abcdef01234567"

        task.updateProperty("""{"commit":{"sha":"$sha"}}""")

        assertThat(propertiesFile.readText()).isEqualTo("other.property=unchanged\ngh.api.commit=$sha\n")
    }
}