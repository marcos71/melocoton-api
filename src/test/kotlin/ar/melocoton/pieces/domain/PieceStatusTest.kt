package ar.melocoton.pieces.domain

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class PieceStatusTest {

    @Test
    fun `RF42_pendingActionOfEachStatus`() {
        assertThat(PieceStatus.IN_PROGRESS.pendingAction).isEqualTo(PendingAction.BISQUE_FIRING)
        assertThat(PieceStatus.BISQUE_FIRED.pendingAction).isEqualTo(PendingAction.GLAZING)
        assertThat(PieceStatus.GLAZED.pendingAction).isEqualTo(PendingAction.FINAL_FIRING)
        assertThat(PieceStatus.FINISHED.pendingAction).isNull()
    }
}
