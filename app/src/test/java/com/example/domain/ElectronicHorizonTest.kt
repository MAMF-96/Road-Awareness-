package com.example.domain

import com.example.data.model.FeatureType
import com.example.domain.ElectronicHorizon.PathCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ElectronicHorizonTest {
  @Test
  fun sameNameBeatsStraighterOtherRoad() {
    val c = listOf(PathCandidate(false, 4, 3.0), PathCandidate(true, 4, 40.0))
    assertEquals(1, ElectronicHorizon.chooseMostProbable(4, c))
  }

  @Test
  fun sameOrHigherClassBeatsLowerClass() {
    val c = listOf(PathCandidate(false, 2, 5.0), PathCandidate(false, 4, 30.0))
    assertEquals(1, ElectronicHorizon.chooseMostProbable(4, c))
  }

  @Test
  fun smallestAngleWinsOnTie() {
    val c = listOf(PathCandidate(false, 3, 30.0), PathCandidate(false, 3, 10.0))
    assertEquals(1, ElectronicHorizon.chooseMostProbable(3, c))
  }

  @Test
  fun sharpTurnOnlyWhenSameRoadTurns_neverUTurn() {
    assertEquals(0, ElectronicHorizon.chooseMostProbable(3, listOf(PathCandidate(true, 3, 90.0))))
    assertNull(ElectronicHorizon.chooseMostProbable(3, listOf(PathCandidate(false, 3, 90.0), PathCandidate(false, 3, 92.0))))
    assertNull(ElectronicHorizon.chooseMostProbable(3, listOf(PathCandidate(false, 3, 170.0))))
  }

  @Test
  fun straightCandidateBeatsSharpSameName() {
    val c = listOf(PathCandidate(true, 3, 100.0), PathCandidate(false, 3, 20.0))
    assertEquals(1, ElectronicHorizon.chooseMostProbable(3, c))
  }

  @Test
  fun branchFeaturePicksMostImportantWithin300m() {
    val hits =
      listOf(
        FeatureType.T_JUNCTION to 80.0,
        FeatureType.CHECKPOINT to 200.0,
        FeatureType.TOLL_PLAZA to 350.0,
      )
    assertEquals(FeatureType.CHECKPOINT to 200.0, ElectronicHorizon.pickBranchFeature(hits))
    assertNull(ElectronicHorizon.pickBranchFeature(listOf(FeatureType.BARRIER to 301.0)))
  }
}
