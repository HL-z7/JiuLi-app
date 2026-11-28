package com.hlz7.jiuli.runtime

import org.junit.Assert.assertEquals
import org.junit.Test

class WorkspacePolicyTest {
    @Test fun importsFirstCopyAndExternalOnlyChanges() {
        assertEquals(ImportDecision.IMPORT, WorkspacePolicy.decide(null, null, "first"))
        assertEquals(ImportDecision.IMPORT, WorkspacePolicy.decide("v1", "v1", "external-v2"))
        assertEquals(ImportDecision.IMPORT, WorkspacePolicy.decide("v1", "v2", "v2"))
    }
    @Test fun neverRevertsLocalEditorOrGitUpdateFromUnchangedSharedCopy() {
        assertEquals(ImportDecision.KEEP_LOCAL, WorkspacePolicy.decide("v1", "local-v2", "v1"))
        assertEquals(ImportDecision.KEEP_LOCAL, WorkspacePolicy.decide("v1", null, "v1"))
    }
    @Test fun rejectsIndependentConcurrentChanges() {
        assertEquals(ImportDecision.CONFLICT, WorkspacePolicy.decide("v1", "editor-v2", "external-v2"))
    }
}
