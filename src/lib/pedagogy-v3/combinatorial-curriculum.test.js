import { describe, expect, it } from 'vitest'
import { loadPedagogyV2Registry, resolvePedagogyTarget } from '../pedagogy-v2/registry.js'
import { createCombinatorialCurriculumPackV3, loadCombinatorialCurriculumRegistryV3 } from './combinatorial-curriculum.js'
import { materializeV3ForPack } from './combinatorial-focus-adapter.js'
import { selectNextStudyFocusV2 } from '../pedagogy-v2/study-planner.js'
import { createStudySessionV2 } from '../pedagogy-v2/study-planner-contracts.js'
import { buildMaskedCompletion } from '../pedagogy-v2/activity-runtime-contracts.js'
import { buildLearnerEvidenceV2 } from '../pedagogy-v2/learner-evidence-contracts.js'
import { aggregateProfileEvidence } from '../pedagogy-v2/learner-model.js'
import { selectNextActivityV2 } from '../pedagogy-v2/lesson-engine.js'
import { createLessonSessionV2 } from '../pedagogy-v2/lesson-engine-contracts.js'

describe('V3 construction curriculum', () => {
  it('adds 48 resolved construction targets behind an opt-in without altering the V2 registry', () => {
    const baseline = loadPedagogyV2Registry()
    const registry = loadCombinatorialCurriculumRegistryV3()
    const pack = createCombinatorialCurriculumPackV3()
    expect(baseline.pack_ids).not.toContain(pack.manifest.pack_id)
    expect(pack.constructions).toHaveLength(48)
    expect(pack.exemplars).toHaveLength(48)
    expect(pack.lexemes).toHaveLength(0)
    for (const exemplar of pack.exemplars) {
      expect(resolvePedagogyTarget(exemplar.pedagogical_targets[0], registry)?.pack_id).toBe(pack.manifest.pack_id)
      expect(exemplar.naturalness_status).toBe('needs_review')
    }
    const supply = materializeV3ForPack(pack)
    expect(supply).toHaveLength(3072)
    for (const exemplar of supply) {
      expect(exemplar.pedagogical_targets[0].target_id).toBe(exemplar.construction_id)
      expect(exemplar.approval_status).toBe('provisional_nonhuman')
    }
  })
  it('offers an unseen, executable grammar focus to the real planner only with V3 enabled', () => {
    const args = {
      registry: loadCombinatorialCurriculumRegistryV3(), learnerStates: [], recentEvidence: [],
      studySession: createStudySessionV2({ study_session_id: 'v3-priority', mode: 'adaptive', now: '2026-09-27T12:00:00Z' }),
    }
    const baseline = selectNextStudyFocusV2(args)
    const enabled = selectNextStudyFocusV2({ ...args, combinatorialSupplyV3: { enabled: true, strict_unseen: true } })
    expect(enabled.focus.pack_id).toBe('pedagogy_v3_constructions')
    expect(enabled.trace.candidates.find(c => c.key === enabled.trace.selected_key).fresh_supply_opportunity).toBe(true)
    expect(baseline.trace.candidates.some(c => c.fresh_supply_opportunity)).toBe(false)
  })
})

describe('completion needs something to complete', () => {
  // "I can drive at night." came as a completion without a gap: the check button
  // stayed disabled and the learner could not go on.
  it('never offers a construction without fixed words as a sentence with a gap', () => {
    const registry = loadCombinatorialCurriculumRegistryV3()
    const pack = registry.packs.find(p => p.manifest.pack_id === 'pedagogy_v3_constructions')
    let n = 0
    const evidence = (target, activity) => buildLearnerEvidenceV2({
      evidence_id: `evidence:gap.${++n}`, profile_id: 'p1', interaction_id: `interaction:${n}`, target, exemplar_id: null, activity,
      attribution: 'direct', outcome: 'correct', occurred_at: new Date(Date.UTC(2026, 8, 1) + n * 60000).toISOString(), source: { source_type: 'test' },
    })
    let chosen = 0
    for (const { construction_id } of pack.constructions) {
      const target = { target_type: 'construction', target_id: construction_id }
      // Whoever recognises and understands it is ready to write it.
      const learnerStates = aggregateProfileEvidence(['recognition', 'comprehension'].flatMap(capability =>
        ['reading', 'listening'].flatMap(modality => Array.from({ length: 3 }, () =>
          evidence(target, { activity_kind: modality === 'reading' ? 'meaning_recognition' : 'listening_recognition', capability, modality })))))
      for (const seed of ['a', 'b', 'c']) {
        const { plan } = selectNextActivityV2({
          pack, learnerStates, session: createLessonSessionV2({ session_id: `gap-${seed}`, now: '2026-09-27T12:00:00Z' }),
          focus: { target_id: construction_id, capability: 'controlled_production', modality: 'writing' },
          combinatorialSupplyV3: { enabled: true, strict_unseen: true }, registryIndex: registry.index,
        })
        if (!plan) continue
        chosen++
        if (plan.recipe === 'fixed_element_completion') expect(buildMaskedCompletion(plan).expected_tokens.length, plan.text_en).toBeGreaterThan(0)
      }
    }
    expect(chosen).toBeGreaterThan(48)
  })
})

describe('the same sentence twice in a row', () => {
  // "The phone is in the bag." closed one session and opened the next one.
  it('hands the focus back when the only sentence for it was the last one answered', () => {
    const registry = loadCombinatorialCurriculumRegistryV3()
    const pack = registry.packs.find(p => p.manifest.pack_id === 'pedagogy_v3_constructions')
    const intro = pack.exemplars.find(e => e.exemplar_id === 'exemplar:v3.location.in.intro')
    const target = intro.pedagogical_targets[0]
    let n = 0
    const learnerStates = aggregateProfileEvidence(['recognition', 'comprehension'].flatMap(capability => ['reading', 'listening'].flatMap(modality =>
      Array.from({ length: 3 }, () => buildLearnerEvidenceV2({
        evidence_id: `evidence:twice.${++n}`, profile_id: 'p1', interaction_id: `interaction:${n}`, target, exemplar_id: null,
        activity: { activity_kind: modality === 'reading' ? 'meaning_recognition' : 'listening_recognition', capability, modality },
        attribution: 'direct', outcome: 'correct', occurred_at: new Date(Date.UTC(2026, 8, 1) + n * 60000).toISOString(), source: { source_type: 'test' },
      })))))
    const choose = (supplyHistory, enabled = true) => selectNextActivityV2({
      pack, learnerStates, session: createLessonSessionV2({ session_id: 'twice', now: '2026-09-27T12:00:00Z' }),
      focus: { target_id: target.target_id, capability: 'controlled_production', modality: 'writing' },
      policy: { recipe_preference: { recipe: 'guided_production' } },
      combinatorialSupplyV3: enabled ? { enabled: true, strict_unseen: true } : null, supplyHistory, registryIndex: registry.index,
    })
    // Everything else about this place was already seen, the introduction last.
    const all = [...pack.exemplars, ...materializeV3ForPack(pack)].filter(e => e.construction_id === intro.construction_id && e !== intro)
    const history = [...all, intro].map(plan => ({ plan }))
    expect(choose(history).status).toBe('focus_exhausted')
    // With another sentence in between it may come back, as any review.
    expect(choose([{ plan: intro }, ...all.map(plan => ({ plan }))]).plan?.text_en).toBe(intro.text_en)
    expect(choose(history, false).status).toBe('activity')
  })
})
