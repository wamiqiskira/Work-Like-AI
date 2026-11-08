package org.hyperstarit.keepitapp.work

import org.junit.Assert.*
import org.junit.Test

class ProjectRulesTest {
    private fun example() = WorkProject(title = "A project", tasks = listOf(
        WorkTask("root", title = "Prepare", order = 0),
        WorkTask("child", parentId = "root", title = "Write a brief", order = 1),
        WorkTask("leaf", title = "Share the plan", order = 2),
    ))

    @Test fun `parents do not inflate progress and cannot hide incomplete work`() {
        val project = example()
        assertEquals(0f, ProjectRules.progress(project.tasks))
        val changed = ProjectRules.updateStatus(project.tasks, "child", "done")
        assertEquals(.5f, ProjectRules.progress(changed))
        assertThrows(IllegalArgumentException::class.java) { ProjectRules.updateStatus(project.tasks, "root", "done") }
        val completeParent = ProjectRules.updateStatus(changed, "root", "done")
        val reopened = ProjectRules.updateStatus(completeParent, "child", "todo")
        assertEquals("todo", reopened.first { it.id == "root" }.status)
    }

    @Test fun `expanding preserves existing work and assigns fresh ids`() {
        val project = example()
        val original = project.tasks.last()
        val draft = PlanDraft("A plan", tasks = listOf(WorkTask("suggestion", title = "First step")))
        val expanded = ProjectRules.appendDraft(project, draft, "child")
        assertEquals(original, expanded.tasks.first { it.id == original.id })
        assertEquals("child", expanded.tasks.last().parentId)
        assertNotEquals("suggestion", expanded.tasks.last().id)
    }

    @Test fun `delete and collapse respect the hierarchy`() {
        val project = example()
        assertEquals(listOf("root", "leaf"), ProjectRules.rows(project.tasks, setOf("root")).map { it.task.id })
        assertEquals(listOf("leaf"), ProjectRules.removeSubtree(project.tasks, "root").map { it.id })
        assertEquals("child", ProjectRules.next(project.tasks)?.id)
    }

    @Test fun `cyclic and missing parents cannot enter storage`() {
        assertThrows(IllegalArgumentException::class.java) { ProjectRules.validate(WorkProject(title = "Broken", tasks = listOf(WorkTask("a", "b", "A"), WorkTask("b", "a", "B")))) }
        assertThrows(IllegalArgumentException::class.java) { ProjectRules.validate(WorkProject(title = "Broken", tasks = listOf(WorkTask("a", "missing", "A")))) }
    }

    @Test fun `a plan becomes ordered, non-blank checklist steps`() {
        val draft = PlanDraft("A plan", tasks = listOf(
            WorkTask("root", title = "Prepare", order = 0),
            WorkTask("child", parentId = "root", title = "  Write a brief  ", order = 1),
            WorkTask("leaf", title = " ", order = 2),
            WorkTask("last", title = "Share the plan", order = 3),
        ))
        assertEquals(listOf("Prepare", "Write a brief", "Share the plan"), stepsFromPlan(draft))
    }
}
