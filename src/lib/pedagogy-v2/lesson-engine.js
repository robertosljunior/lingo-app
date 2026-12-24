import { materializeV3ForPack, isV3, assertNoAvoidableLiteralRepeatV3 } from '../pedagogy-v3/combinatorial-focus-adapter.js'
// lesson-engine.js — lesson engine V2 (Slice V2.3-R): pure, deterministic
// next-activity selection over authored V2 content and the APPROVED learner
// model V2 (per-capability-key lanes, exposure, retention, evidence levels).
//
// Hard guarantees:
//   - never invents learner-facing language: plans use authored exemplars or,
//     behind the V2.24 pilot flag, pre-approved licensed compositions whose
//     surfaces/signatures come from authored banks; recognition distractors
//     still come from authored translations (source_exemplar_id);
//   - no Math.random, no Date.now in this module: time arrives via the session
//     (session.now) or context; ties are broken by a seeded deterministic hash
//     so different seeds may only permute EQUAL-score candidates;
//   - every taxonomy is imported from the approved V2.2 contracts;
//   - all pedagogical thresholds live in the versioned policy.

import { EXPOSURE_STAGES, stageIndex } from './contracts.js'
import { deriveSupportTier } from './learner-evidence-contracts.js'
import {
  getPrimaryTargets, getSecondaryTargets, getV2Prerequisites,
  getV1BridgePrerequisites, getIntendedNewItems, getConstruction,
} from './query.js'
import {
  LESSON_ENGINE_V2_VERSION, LESSON_RECIPES,
  DEFAULT_LESSON_ENGINE_POLICY_V2, mergeLessonEnginePolicyV2,
  newItemsIntroducedInSessionV2, ACTIVITY_PLAN_V2_VERSION,
} from './lesson-engine-contracts.js'
import {
  indexStatesByTargetId, getLane, laneMeets, exposureCount,
  assessTargetPrerequisite, bestOverallMastery, independentUnlocked,
  retentionDueRatio, lastAssessedOutcomeByTarget, capabilityGateMetV2,
  RECOGNITION_CAPABILITY_KEYS, PRODUCTION_CAPABILITY_KEYS,
} from './lesson-engine-state-queries.js'
import { canTrainIndependentV2 } from './training-affordances.js'
import {
  buildRecentExemplarUsageV2, exemplarRecencyRank, seededShuffle, seededTokenShuffle,
} from './experience-diversity.js'
import { isLicensedRealization } from './licensed-realization-contracts.js'
import { materializeLicensedRealizationsForPack } from './licensed-realizations.js'

export { DEFAULT_LESSON_ENGINE_POLICY_V2, mergeLessonEnginePolicyV2 }

// Recommended initial progression (§ heuristic, NOT a rigid chain): earlier
// rungs with open gaps score higher via the `ladder` component, but nothing
// here hard-blocks a later capability whose gate is open.
const CAPABILITY_LADDER = ['recognition', 'comprehension', 'controlled_production', 'free_production', 'pronunciation']
const RECOGNITION_KEYS = RECOGNITION_CAPABILITY_KEYS
const PRODUCTION_KEYS = PRODUCTION_CAPABILITY_KEYS

const clamp01 = (x) => Math.max(0, Math.min(1, x))

// FNV-1a — deterministic tie-break hash (seed + candidate identity).
function tieHash(str) {
  let h = 2166136261
  for (let i = 0; i < str.length; i++) { h ^= str.charCodeAt(i); h = Math.imul(h, 16777619) }
  return h >>> 0
}

// Fixed pt-BR instruction copy per recipe (static UI strings, not generated
// language — the learner-facing sentences are always authored exemplars).
const INSTRUCTIONS_PT = {
  exposure: 'Leia a frase com atenção e observe como ela é usada.',
  meaning_recognition: 'Escolha a tradução correta da frase.',
  listening_recognition: 'Ouça a frase e escolha a tradução correta.',
  context_recognition: 'Em qual situação essa frase faria sentido?',
  fixed_element_completion: 'Complete a frase com o que está faltando.',
  word_order_reconstruction: 'Coloque as palavras na ordem correta.',
  guided_production: 'Produza a frase em inglês para esta situação.',
  free_production: 'Responda à situação em inglês, com suas palavras.',
  pronunciation: 'Leia a frase em voz alta.',
}

// ---- multi-pack scope (Slice V2.5) ------------------------------------------
// The engine receives a FORMAL scope { registry, pack_id, lexeme_id } — never
// an informal array of packs. During a normal session only exemplars of the
// active pack are candidates; prerequisites and constructions resolve across
// the whole registry; learner states are consulted for targets of ANY pack.

function buildRegistryEntityIndex(registry) {
  const entities = new Map() // entity id → { pack_id, entity }
  for (const p of registry?.packs || []) {
    const packId = p.manifest?.pack_id
    const add = (id, entity) => { if (id && !entities.has(id)) entities.set(id, { pack_id: packId, entity }) }
    for (const l of p.lexemes || []) add(l.lexeme_id, l)
    for (const s of p.senses || []) add(s.sense_id, s)
    for (const c of p.constructions || []) add(c.construction_id, c)
    for (const f of p.communicative_functions || []) add(f.function_id, f)
    for (const e of p.exemplars || []) add(e.exemplar_id, e)
  }
  return entities
}

// ---- prerequisite assessment (tri-state) ------------------------------------

function assessExemplarPrerequisites(exemplar, statesById, policy, resolveV1Skill, registryIndex = null, activePackId = null) {
  const assessments = []
  for (const pr of getV2Prerequisites(exemplar)) {
    const status = assessTargetPrerequisite(statesById, pr.ref, policy.thresholds.prerequisite)
    const assessment = { kind: 'v2', type: pr.type, ref: pr.ref, status, blocking: status !== 'met' }
    // Trace requirement: record when a prerequisite is OWNED by another pack.
    const ownerPackId = registryIndex?.get(pr.ref)?.pack_id ?? null
    if (ownerPackId && activePackId && ownerPackId !== activePackId) {
      assessment.external = true
      assessment.owner_pack_id = ownerPackId
    }
    assessments.push(assessment)
  }
  for (const pr of getV1BridgePrerequisites(exemplar)) {
    let status = 'unknown'
    if (typeof resolveV1Skill === 'function') {
      const r = resolveV1Skill(pr.ref)
      status = r === true ? 'met' : r === false ? 'unmet' : 'unknown'
    }
    // Never silently assumed met: unknown stays unknown, advisory by default,
    // blocking only under an explicit strict policy.
    assessments.push({
      kind: 'grammar_skill_v1', type: pr.type, ref: pr.ref, status,
      blocking: policy.v1_bridge_mode === 'strict' && status !== 'met',
      advisory: policy.v1_bridge_mode !== 'strict',
    })
  }
  return assessments
}

// ---- recipe gates (soft ladder over the approved capability keys) -----------

function anyKeyMeets(state, keys, threshold) {
  return keys.some((k) => laneMeets(getLane(state, k, 'overall'), threshold))
}

function recipeGateOpen({ recipe, capability, modality, primaries, presented, statesById, policy }) {
  const st = (id) => statesById.get(id)
  // First contact only: something presented is still unseen. (The only gate
  // that is per-recipe rather than per-capability.)
  if (recipe.recipe === 'exposure') return presented.some((id) => exposureCount(st(id)) === 0)
  // Every other recipe gate IS the capability gate — shared with the planner's
  // modality-expansion readiness via capabilityGateMetV2 (Slice V2.9), so the
  // planner can never propose a domain this engine would refuse.
  return primaries.every((id) => capabilityGateMetV2(st(id), capability, modality, policy.thresholds))
}

// ---- recognition options (authored translations only) -----------------------

// Structural normalization for translation comparison: two authored pt-BR
// sentences that differ only in case/punctuation/whitespace are the SAME
// alternative and may never appear together as distinct options. This is a
// structural audit only — no regex attempt at deep synonymy.
export function normalizeTranslationPt(text) {
  return String(text || '')
    .toLowerCase()
    .normalize('NFD').replace(/[\u0300-\u036f]/g, '')
    .replace(/[.,;:!?…"'()\-]/g, ' ')
    .replace(/\s+/g, ' ')
    .trim()
}

export function buildRecognitionOptionsV2(pack, exemplar, minOptions) {
  return buildRecognitionOptions(pack, exemplar, minOptions)
}

function buildRecognitionOptions(pack, exemplar, minOptions) {
  const targetSenses = new Set(exemplar.sense_ids || [])
  const rows = [{ text_pt: exemplar.text_pt, source_exemplar_id: exemplar.exemplar_id, is_target: true }]
  const seenNormalized = new Set([normalizeTranslationPt(exemplar.text_pt)])
  const others = (pack.exemplars || []).filter((o) =>
    o.exemplar_id !== exemplar.exemplar_id && o.text_pt && o.text_pt !== exemplar.text_pt)
  // Prefer distractors realizing a DIFFERENT sense (meaning contrast), fall
  // back to same-sense exemplars; authored order keeps it deterministic.
  const ordered = [
    ...others.filter((o) => !(o.sense_ids || []).some((sid) => targetSenses.has(sid))),
    ...others.filter((o) => (o.sense_ids || []).some((sid) => targetSenses.has(sid))),
  ]
  for (const o of ordered) {
    if (rows.length >= minOptions) break
    const normalized = normalizeTranslationPt(o.text_pt)
    if (seenNormalized.has(normalized)) continue // identical or near-identical translation
    seenNormalized.add(normalized)
    rows.push({ text_pt: o.text_pt, source_exemplar_id: o.exemplar_id, is_target: false })
  }
  if (rows.length < minOptions) return null
  rows.sort((a, b) => (a.text_pt < b.text_pt ? -1 : a.text_pt > b.text_pt ? 1 : 0))
  return rows.map((r, i) => ({ option_id: `option:${i + 1}`, ...r }))
}

// Context-recognition options (Slice V2.19): the correct option is THIS
// exemplar's authored situation (context); distractors are OTHER exemplars'
// authored contexts, preferring a DIFFERENT sense so the contrast is meaningful.
// Never generated — every option is authored context text.
export function buildContextOptionsV2(pack, exemplar, minOptions) {
  const target = String(exemplar.context || '').trim()
  if (!target) return null
  const targetSenses = new Set(exemplar.sense_ids || [])
  const rows = [{ text_pt: target, source_exemplar_id: exemplar.exemplar_id, is_target: true }]
  const seen = new Set([normalizeTranslationPt(target)])
  const others = (pack.exemplars || []).filter((o) => o.exemplar_id !== exemplar.exemplar_id && o.context)
  const ordered = [
    ...others.filter((o) => !(o.sense_ids || []).some((sid) => targetSenses.has(sid))),
    ...others.filter((o) => (o.sense_ids || []).some((sid) => targetSenses.has(sid))),
  ]
  for (const o of ordered) {
    if (rows.length >= minOptions) break
    const norm = normalizeTranslationPt(o.context)
    if (seen.has(norm)) continue
    seen.add(norm)
    rows.push({ text_pt: String(o.context).trim(), source_exemplar_id: o.exemplar_id, is_target: false })
  }
  if (rows.length < minOptions) return null
  rows.sort((a, b) => (a.text_pt < b.text_pt ? -1 : a.text_pt > b.text_pt ? 1 : 0))
  return rows.map((r, i) => ({ option_id: `option:${i + 1}`, ...r }))
}

// ---- planned evidence -------------------------------------------------------
// Declares the evidence a future assessment slice COULD record — nothing is
// written here. Attributions are exactly the approved direct/indirect/exposure.

function plannedEvidenceFor(recipe, exemplar, capability, modality) {
  const targets = exemplar.pedagogical_targets || []
  const activity = { activity_kind: recipe.activity_kind, capability, modality }
  const entry = (t, attribution, possible_outcomes, condition = null) => ({
    target: { target_type: t.target_type, target_id: t.target_id },
    attribution,
    activity,
    possible_outcomes,
    ...(condition ? { condition } : {}),
  })
  switch (recipe.attribution_rule) {
    case 'exposure':
      // Only what is actually presented, observed — never assessed.
      return targets.map((t) => entry(t, 'exposure', ['observed']))
    case 'meaning_first':
      return targets.map((t) => entry(
        t,
        ['sense', 'communicative_function'].includes(t.target_type) ? 'direct' : 'indirect',
        ['correct', 'incorrect']))
    case 'form_first':
      return targets.map((t) => entry(
        t,
        ['construction', 'lexeme_usage'].includes(t.target_type) ? 'direct' : 'indirect',
        ['correct', 'partial', 'incorrect']))
    case 'assessed_only':
      // Free production: direct evidence ONLY for targets actually assessed —
      // the plan cannot promise assessment, so every entry is conditional.
      return targets.map((t) => entry(
        t,
        t.role === 'primary' ? 'direct' : 'indirect',
        ['correct', 'partial', 'incorrect'],
        'only_if_target_assessed'))
    default:
      return []
  }
}

// ---- presentation / response contract ---------------------------------------

function buildPresentation({ recipe, exemplar, variant, options, presentationSeed = null, diversityOn = true }) {
  const base = { instructions_pt: INSTRUCTIONS_PT[recipe.recipe] }
  switch (recipe.recipe) {
    case 'exposure':
      return { ...base, show: ['text_en', 'text_pt', 'context'] }
    case 'meaning_recognition':
      return { ...base, show: ['text_en'], options }
    case 'context_recognition':
      // Present the EN sentence; options are authored pt-BR situations.
      return { ...base, show: ['text_en'], options, option_kind: 'authored_context' }
    case 'listening_recognition':
      return {
        ...base, show: [], options,
        audio_reference: { type: 'authored_exemplar_audio', exemplar_id: exemplar.exemplar_id },
      }
    case 'fixed_element_completion':
      return {
        ...base, show: ['text_pt', 'context'],
        masked_text_source: { exemplar_id: exemplar.exemplar_id, mask: 'construction_fixed_elements' },
      }
    case 'word_order_reconstruction': {
      // Slice V2.19: present the token bank in a deterministic seeded order
      // instead of always-lexicographic. canonicalOrderTokens() (the correct
      // answer) is untouched; the plan carries the FINAL presented order so the
      // renderer never runs its own randomness, and the shuffle can never
      // accidentally equal the canonical sentence.
      const canonical = String(exemplar.text_en || '').trim().split(/\s+/)
      const useShuffle = diversityOn && presentationSeed && canonical.length > 1
      const presented = useShuffle
        ? seededTokenShuffle(canonical, `${presentationSeed}|tokens`)
        : null
      return {
        ...base, show: ['text_pt'],
        token_source: presented
          ? {
            exemplar_id: exemplar.exemplar_id, tokenization: 'text_en_whitespace',
            presentation_order: 'seeded_shuffle', presentation_seed: `${presentationSeed}|tokens`,
            presented_tokens: presented,
          }
          : { exemplar_id: exemplar.exemplar_id, tokenization: 'text_en_whitespace', presentation_order: 'lexicographic' },
      }
    }
    case 'guided_production':
      return {
        ...base, show: ['context', 'text_pt'],
        model_reference: variant.features.includes('model_sentence') ? { exemplar_id: exemplar.exemplar_id } : null,
      }
    case 'free_production':
      return { ...base, show: ['context'] }
    case 'pronunciation':
      return {
        ...base, show: ['text_en'],
        audio_reference: variant.features.includes('audio_replay')
          ? { type: 'authored_exemplar_audio', exemplar_id: exemplar.exemplar_id } : null,
      }
    default:
      return base
  }
}

function buildResponseContract({ recipe, exemplar, modality, options }) {
  const expected_reference = { exemplar_id: exemplar.exemplar_id, text_en: exemplar.text_en }
  switch (recipe.response_type) {
    case 'acknowledge':
      return { response_type: 'acknowledge', evaluation: 'none' }
    case 'option_select':
      return {
        response_type: 'option_select',
        correct_option_id: options.find((o) => o.is_target).option_id,
        evaluation: 'option_match',
      }
    case 'text_input':
      return { response_type: 'text_input', expected_reference, evaluation: 'reference_match' }
    case 'ordered_tokens':
      return { response_type: 'ordered_tokens', expected_reference, evaluation: 'reference_match' }
    case 'produced_text':
      return {
        response_type: modality === 'speaking' ? 'spoken_text' : 'text_input',
        expected_reference,
        evaluation: 'external_assessment_required',
      }
    case 'spoken_audio':
      return { response_type: 'spoken_audio', expected_reference, evaluation: 'external_assessment_required' }
    default:
      return { response_type: 'acknowledge', evaluation: 'none' }
  }
}

// ---- selection --------------------------------------------------------------

// runtimeAvailability (optional, Slice V2.4): { unavailable: [{ recipe,
// modality|null, reason }] } — technical execution restrictions computed by the
// runtime (runtime-capabilities.js). Not pedagogy: filtered candidates land in
// the trace's `excluded` with the runtime reason code verbatim.
function runtimeUnavailableReason(runtimeAvailability, recipe, modality) {
  const hit = (runtimeAvailability?.unavailable || []).find((u) =>
    u.recipe === recipe && (u.modality == null || u.modality === modality))
  return hit ? hit.reason : null
}

// `focus` (optional, Slice V2.6): a restriction handed down by the Study
// Planner — { target_id, capability, modality }, every field optional. The
// engine keeps FULL authority over exemplar/recipe/support choice within the
// restriction; the planner never picks activities.
//
// `licensedRealizations` (optional, V2.24 pilot) is deliberately OUTSIDE the
// versioned pedagogy policy so `enabled !== true` is byte-for-byte baseline.
// `{ enabled:true, allow_provisional:true }` exists only for the technical pilot;
// production must not opt into provisional signatures.
export function selectNextActivityV2({ session, scope = null, pack = null, learnerStates, recentEvidence, policy = {}, context = null, resolveV1Skill = null, runtimeAvailability = null, focus = null, licensedRealizations = null, combinatorialSupplyV3 = null, supplyHistory = [] } = {}) {
  const p = mergeLessonEnginePolicyV2(policy)

  // Resolve the active pack: either through the formal multi-pack scope or the
  // legacy single-pack parameter (kept for single-pack callers/tests).
  let activePack = pack
  let registryIndex = null
  if (scope) {
    if (!scope.registry || !scope.pack_id) throw new Error('SCOPE_INVALID:registry and pack_id are required')
    activePack = (scope.registry.packs || []).find((x) => x.manifest?.pack_id === scope.pack_id) || null
    if (!activePack) throw new Error(`SCOPE_PACK_UNKNOWN:${scope.pack_id}`)
    registryIndex = buildRegistryEntityIndex(scope.registry)
    if (scope.lexeme_id && !registryIndex.has(scope.lexeme_id)) throw new Error(`SCOPE_LEXEME_UNKNOWN:${scope.lexeme_id}`)
  }
  const activePackId = activePack?.manifest?.pack_id || null
  const activeLexemeId = scope?.lexeme_id ?? activePack?.manifest?.primary_lexeme_id ?? null
  const activeLexeme = activeLexemeId
    ? (registryIndex?.get(activeLexemeId)?.entity ?? (activePack?.lexemes || []).find((l) => l.lexeme_id === activeLexemeId) ?? null)
    : null
  // Cross-pack construction resolution (an exemplar may formally reference a
  // construction owned by a dependency pack); in-pack resolution otherwise.
  const resolveConstruction = (id) => registryIndex?.get(id)?.entity ?? getConstruction(activePack, id)

  const states = learnerStates ?? context?.learner_states ?? []
  const recent = recentEvidence ?? context?.recent_evidence ?? []
  const nowIso = session?.now ?? context?.now
  const nowMs = Date.parse(nowIso)
  const statesById = indexStatesByTargetId(states)
  const history = session?.history || []
  // V2.22-UX2 §5/§29 — optional authored SCOPE. A contextual collection narrows
  // the authored parent universe before anything else runs. V2.24 derives only
  // descendants of parents already inside that literal scope; a derived id can
  // never make an excluded parent eligible.
  const scopedExemplarIds = scope?.allowed_exemplar_ids ? new Set(scope.allowed_exemplar_ids) : null
  const authoredExemplars = scopedExemplarIds
    ? (activePack?.exemplars || []).filter((e) => scopedExemplarIds.has(e.exemplar_id))
    : (activePack?.exemplars || [])
  const licensedEnabled = licensedRealizations?.enabled === true
  const allowedParentIds = new Set(authoredExemplars.map((e) => e.exemplar_id))
  const derivedExemplars = licensedEnabled
    ? materializeLicensedRealizationsForPack(activePack, {
      allowProvisional: licensedRealizations?.allow_provisional === true,
    }).filter((e) => allowedParentIds.has(e.provenance?.parent_exemplar_id))
    : []
  const v3Enabled = combinatorialSupplyV3?.enabled === true
  const v3Exemplars = v3Enabled ? materializeV3ForPack(activePack, allowedParentIds) : []
  const seenTexts = new Set(supplyHistory.map(row => row.plan?.text_en).filter(Boolean))
  const seenIds = new Set(supplyHistory.map(row => row.plan?.realization_id).filter(Boolean))
  // The sentence just answered, also when that was at the end of yesterday's session.
  const lastText = supplyHistory.at(-1)?.plan?.text_en
  const exemplars = [...authoredExemplars, ...derivedExemplars, ...v3Exemplars]
  const exemplarById = new Map(exemplars.map((e) => [e.exemplar_id, e]))

  // Slice V2.19 — cross-session exemplar recency, derived from the ALREADY
  // persisted evidence tail (no new store, DB_VERSION unchanged). Counted per
  // INTERACTION so a multi-target exemplar is not over-counted.
  const diversity = p.diversity || {}
  const diversityOn = diversity.enabled !== false
  const recentWindow = diversity.recent_exemplar_interactions ?? 6
  const recentUsage = buildRecentExemplarUsageV2(recent, { window: recentWindow })
  // context_items of exemplars seen inside the recency window — the ONLY signal
  // used for context diversity (authored, exact match, never inferred).
  const recentContextItems = new Set()
  recentUsage.forEach((entry, xid) => {
    if (entry.interactions_since_seen >= recentWindow) return
    const ex = exemplarById.get(xid)
    for (const ci of ex?.context_items || []) recentContextItems.add(ci)
  })

  const baseDecision = {
    decision_version: 1,
    engine_version: LESSON_ENGINE_V2_VERSION,
    policy_version: p.policy_version,
    session_id: session?.session_id,
  }

  if (history.length >= p.max_activities_per_session) {
    return { ...baseDecision, status: 'session_complete', plan: null, trace: null }
  }

  // Slice V2.8 invariant: an independence focus demands UNAIDED (tier-none)
  // assessed evidence. If the engine has no executable independent recipe for
  // this (capability, modality) — e.g. recognition/comprehension only offer
  // scaffolded recipes — the focus is IMPOSSIBLE. Reject it explicitly instead
  // of silently serving a supported activity (which would never move the
  // independent lane and would trap the trajectory in a loop).
  if (focus?.require_independent && focus.capability
    && !canTrainIndependentV2(focus.capability, focus.modality ?? null, { runtimeAvailability })) {
    return {
      ...baseDecision,
      status: 'focus_not_executable',
      reason: 'FOCUS_INDEPENDENCE_NOT_EXECUTABLE',
      plan: null,
      trace: {
        trace_version: 1,
        engine_version: LESSON_ENGINE_V2_VERSION,
        policy_version: p.policy_version,
        reason: 'FOCUS_INDEPENDENCE_NOT_EXECUTABLE',
        focus: { capability: focus.capability, modality: focus.modality ?? null, require_independent: true },
      },
    }
  }

  const introduced = newItemsIntroducedInSessionV2(session)
  const budgetRemaining = Math.max(0, p.new_item_budget_per_session - introduced.size)
  const recentExemplars = history.slice(-p.exemplar_cooldown).map((h) => h.exemplar_id)
  const lastActivity = history[history.length - 1] || null
  const modalitiesUsed = new Set(history.map((h) => h.modality))
  const lastOutcome = lastAssessedOutcomeByTarget(recent)

  // Curricular frontier: earliest stage whose exemplar still has a primary
  // target NOT consolidated in recognition. Stages steer scoring, never block.
  const maxStageIdx = EXPOSURE_STAGES.length - 1
  let frontierIdx = maxStageIdx
  let frontierFound = false
  for (const e of exemplars) {
    const primaries = getPrimaryTargets(e).map((t) => t.target_id)
    if (!primaries.length) continue
    const consolidated = primaries.every((id) =>
      anyKeyMeets(statesById.get(id), RECOGNITION_KEYS, p.thresholds.advancement))
    if (!consolidated) {
      const idx = stageIndex(e.exposure_stage)
      if (!frontierFound || idx < frontierIdx) { frontierIdx = idx; frontierFound = true }
    }
  }

  const excluded = []
  const prereqByExemplar = new Map()

  const buildCandidates = (skipCooldown) => {
    const out = []
    exemplars.forEach((exemplar, authoredIndex) => {
      const primaryTargets = getPrimaryTargets(exemplar)
      const primaries = primaryTargets.map((t) => t.target_id)
      if (!primaries.length) return
      const presented = (exemplar.pedagogical_targets || []).map((t) => t.target_id)
      const exclude = (reason, recipe = null) => {
        if (!skipCooldown) excluded.push({ exemplar_id: exemplar.exemplar_id, ...(recipe ? { recipe } : {}), reason })
      }

      // Targeted practice: only exemplars declaring the focused target.
      if (p.targeted_practice?.target_id && !presented.includes(p.targeted_practice.target_id)) {
        exclude('not_targeted'); return
      }

      // Study-planner focus target: same semantics as targeted practice.
      if (focus?.target_id && !presented.includes(focus.target_id)) {
        exclude('not_focus_target'); return
      }

      // Tri-state prerequisites (V2 blocking; V1 bridges advisory by default).
      const assessments = assessExemplarPrerequisites(exemplar, statesById, p, resolveV1Skill, registryIndex, activePackId)
      prereqByExemplar.set(exemplar.exemplar_id, assessments)
      const blocking = assessments.find((a) => a.blocking)
      if (blocking) { exclude(`prerequisite_${blocking.status}:${blocking.ref}`); return }

      // New-item budget: only items with NO exposure at all still count as new.
      const newRefs = getIntendedNewItems(exemplar).map((n) => n.ref)
        .filter((ref) => exposureCount(statesById.get(ref)) === 0 && !introduced.has(ref))
      if (newRefs.length > budgetRemaining) { exclude('new_item_budget_exceeded'); return }

      if (!skipCooldown && recentExemplars.includes(exemplar.exemplar_id)) {
        exclude('exemplar_cooldown'); return
      }

      for (const recipe of LESSON_RECIPES) {
        // Tier-1 licensed variants have no authored context. Their recipe set is
        // a derived contract, not a suggestion: exclude unsupported shapes per
        // exemplar and expose the reason in trace. This check intentionally runs
        // before presentation_variant_of so context_recognition is observable.
        if ((isLicensedRealization(exemplar) || isV3(exemplar))
          && !(exemplar.eligible_recipes || []).includes(recipe.recipe)) {
          exclude('recipe_requires_context', recipe.recipe); continue
        }
        // A construction that fixes no words has nothing to hide. Offering it as a
        // completion would show a sentence without a gap, and no way to go on.
        if (recipe.recipe === 'fixed_element_completion'
          && !resolveConstruction(exemplar.construction_id)?.fixed_elements?.length) {
          exclude('completion_without_gap', recipe.recipe); continue
        }
        // Presentation-only variants (Slice V2.19 context_recognition) are never
        // scored as independent candidates — they only ever REPLACE a chosen
        // activity's presentation, so they can't change the trained focus.
        if (recipe.presentation_variant_of) continue
        for (const [capability, modality] of recipe.pairs) {
          // Study-planner focus restriction on capability/modality. When the
          // focus names a capability (deepen/review/remediate/independence),
          // the engine must TRAIN that capability — exposure is filtered too,
          // so a review never turns into a first-contact exposure of an
          // un-exposed co-target. Introduction focuses carry no capability and
          // let exposure through (the exposure gate limits it to new material).
          const exposureExempt = recipe.recipe === 'exposure' && !focus?.capability
          if (focus?.capability && capability !== focus.capability && !exposureExempt) {
            exclude('not_focus_capability', recipe.recipe); continue
          }
          if (focus?.modality && modality !== focus.modality && !exposureExempt) {
            exclude('not_focus_modality', recipe.recipe); continue
          }
          const runtimeReason = runtimeUnavailableReason(runtimeAvailability, recipe.recipe, modality)
          if (runtimeReason) { exclude(runtimeReason, recipe.recipe); continue }
          if (!recipeGateOpen({ recipe, capability, modality, primaries, presented, statesById, policy: p })) continue
          let options = null
          if (recipe.needs_options) {
            // Keep V2.25's distractor variable frozen: derived targets use the
            // existing authored pack as the distractor source. V2.26 owns any
            // change to recognition-set selection.
            options = buildRecognitionOptions(activePack, exemplar, p.min_recognition_options)
            if (!options) { exclude('no_safe_options', recipe.recipe); continue }
          }
          const capKey = `${modality}_${capability}`
          for (const variant of recipe.variants) {
            // Slice V2.8: an independence focus may ONLY be served by an
            // independent (tier-none) variant — never a supported fallback.
            if (focus?.require_independent && variant.lane !== 'independent') continue
            if (variant.lane === 'independent'
              && !primaries.every((id) => independentUnlocked(statesById.get(id), capKey, p.thresholds))) continue
            out.push(scoreCandidate({ exemplar, authoredIndex, primaryTargets, primaries, newRefs, recipe, capability, modality, capKey, variant, options }))
          }
        }
      }
    })
    return out
  }

  const scoreCandidate = ({ exemplar, authoredIndex, primaryTargets, primaries, newRefs, recipe, capability, modality, capKey, variant, options }) => {
    // `need`: how weak the trained lane is for the weakest primary target.
    // Independent variants train (and are scored on) the independent lane.
    const laneName = variant.lane === 'independent' ? 'independent' : 'overall'
    let weakest = 1
    for (const id of primaries) {
      const m = getLane(statesById.get(id), capKey, laneName)?.mastery_estimate
      weakest = Math.min(weakest, m ?? 0)
    }
    const need = clamp01(1 - weakest)

    let retention = 0
    for (const id of primaries) {
      retention = Math.max(retention, clamp01(
        retentionDueRatio(statesById.get(id), capKey, { nowMs, defaultIntervalDays: p.retention.default_interval_days })
        / p.retention.due_cap))
    }

    const progression = clamp01(1 - Math.abs(stageIndex(exemplar.exposure_stage) - frontierIdx) / Math.max(1, maxStageIdx))

    let capability_gap = 0
    for (const id of primaries) {
      const state = statesById.get(id)
      if (!state) continue
      const cur = getLane(state, capKey, 'overall')?.mastery_estimate ?? 0
      capability_gap = Math.max(capability_gap, clamp01(bestOverallMastery(state) - cur))
    }

    const ladder = (CAPABILITY_LADDER.length - 1 - CAPABILITY_LADDER.indexOf(capability)) / (CAPABILITY_LADDER.length - 1)
    const independence = variant.lane === 'independent' ? 1 : 0
    // Novelty credit belongs to FIRST CONTACT: only the exposure recipe scores
    // it. Other recipes presenting a still-new item pay the budget (they do
    // expose the learner) but earn no introduction bonus.
    const novelty = recipe.recipe === 'exposure' && newRefs.length > 0 ? 1 : 0

    let diversity = 0.5
    if (lastActivity && lastActivity.construction_id === exemplar.construction_id) diversity -= 0.5
    if (!modalitiesUsed.has(modality)) diversity += 0.5
    diversity = clamp01(diversity)

    const recentlyMissed = primaries.some((id) => lastOutcome.get(id) === 'incorrect')
    const remediation = recentlyMissed && variant.lane === 'supported' ? 1 : 0

    // V2.22-UX2 §13 — advisory recipe preference. This is the LAST thing that
    // touches the decision and it is a score component, not a filter: every
    // candidate here already passed the prerequisite, runtime, recipe and
    // independence gates, so preferring one recipe can only reorder legitimate
    // options. When the preferred recipe has no eligible candidate the session
    // simply proceeds with the best real activity — never a forced plan.
    const recipe_preference = p.recipe_preference?.recipe === recipe.recipe ? 1 : 0

    const components = { need, retention, progression, capability_gap, ladder, independence, novelty, diversity, remediation, recipe_preference }
    let score = 0
    for (const [k, v] of Object.entries(components)) score += (p.weights[k] ?? 0) * v
    return {
      exemplar, authoredIndex, primaryTargets, primaries, newRefs,
      recipe, capability, modality, capKey, variant, options,
      components, score: Math.round(score * 1e6) / 1e6,
    }
  }

  let candidates = buildCandidates(false)
  let cooldownBypass = false
  if (!candidates.length && excluded.some((x) => x.reason === 'exemplar_cooldown')) {
    candidates = buildCandidates(true) // unchanged V2 fallback; V3 strict filtering follows
    cooldownBypass = true
  }

  const compatibleCandidates = candidates
  const tuple = c => `${c.recipe.recipe}|${c.capability}|${c.modality}`
  const v3Tuples = new Set(candidates.filter(c => isV3(c.exemplar)).map(tuple))
  if (v3Enabled) {
    candidates = candidates.filter(c => {
      if (isV3(c.exemplar) && (seenTexts.has(c.exemplar.text_en) || seenIds.has(c.exemplar.realization_id))) return false
      // Twice in a row is a repetition even where nothing else serves this focus:
      // the focus is handed back as exhausted and the resolver takes another one.
      if (c.exemplar.text_en === lastText) return false
      // For supported tuples, consume the entire unseen supply before reuse.
      if (v3Tuples.has(tuple(c)) && seenTexts.has(c.exemplar.text_en)) return false
      return true
    })
  }
  const exhausted = v3Enabled && compatibleCandidates.length > 0 && candidates.length === 0
  const compactCandidates = candidates.map((c) => ({
    exemplar_id: c.exemplar.exemplar_id,
    recipe: c.recipe.recipe,
    capability: c.capability,
    modality: c.modality,
    lane: c.variant.lane,
    score: c.score,
  }))

  const traceBase = {
    trace_version: 1,
    engine_version: LESSON_ENGINE_V2_VERSION,
    policy_version: p.policy_version,
    considered: candidates.length,
    cooldown_bypass: cooldownBypass && !v3Enabled,
    combinatorial_supply_v3: {
      enabled: v3Enabled, strict_unseen: v3Enabled,
      requested_focus: focus,
      mapped_focus_ids: [...new Set(v3Exemplars.map(e => e.focus_id))],
      materialized: v3Exemplars.length,
      already_seen: v3Exemplars.filter(e => seenIds.has(e.realization_id) || seenTexts.has(e.text_en)).length,
      focus_exhausted: exhausted,
    },
    frontier_stage: EXPOSURE_STAGES[frontierIdx],
    budget: { limit: p.new_item_budget_per_session, introduced: [...introduced].sort(), remaining_before: budgetRemaining },
    licensed_realizations: {
      enabled: licensedEnabled,
      materialized: derivedExemplars.length,
      provisional_allowed: licensedEnabled && licensedRealizations?.allow_provisional === true,
    },
    excluded,
    candidates: compactCandidates,
  }

  if (!candidates.length) {
    return { ...baseDecision, status: exhausted ? 'focus_exhausted' : 'no_eligible_activity', plan: null, trace: traceBase }
  }

  // Deterministic pick. Baseline pedagogy is unchanged: the highest score is
  // the ceiling. Slice V2.19 layers EXPERIENCE DIVERSITY on top — but only
  // among candidates within a pedagogically-acceptable band of the best score,
  // so a materially weaker activity never wins just for being novel.
  const seed = String(session?.seed ?? session?.session_id ?? '')
  const bestScore = candidates.reduce((m, c) => Math.max(m, c.score), -Infinity)

  // Annotate every candidate with its cross-session recency (per interaction).
  for (const c of candidates) {
    const r = exemplarRecencyRank(recentUsage, c.exemplar.exemplar_id, recentWindow)
    c._within_window = r.within_window
    c._since_seen = r.interactions_since_seen
    // context repeat: how many of this exemplar's context_items were just seen.
    c._context_repeat = (c.exemplar.context_items || [])
      .reduce((n, ci) => n + (recentContextItems.has(ci) ? 1 : 0), 0)
  }

  const seededTie = (list) => {
    let picked = list[0]
    let bestHash = Infinity
    for (const c of list) {
      const h = tieHash(`${seed}|${c.exemplar.exemplar_id}|${c.recipe.recipe}|${c.capKey}|${c.variant.lane}`)
      if (h < bestHash) { bestHash = h; picked = c }
    }
    return picked
  }

  // The pedagogical winner (max score, exact-tie seeded) is the ANCHOR. It fixes
  // WHAT is trained: target, capability, modality, lane are taken from it and
  // NEVER changed by diversity (acceptance §4, "NÃO RANDOMIZAR O FOCO").
  const anchor = seededTie(candidates.filter((c) => c.score === bestScore))
  // The target the anchor fixes for this decision. Everything downstream — the
  // same-focus band AND the target the plan reports as primary — is anchored to
  // it, so a diversity swap can change the SENTENCE but never the focus.
  const anchorTarget = anchor.primaries[0]

  let best
  let diversityApplied = false
  let recipeShare = 0
  let recipeShareSwapApplied = false
  // V2.21 §9 — pool/band observability. Filled in below; emitted in the trace so
  // the audit can prove whether the acceptable band is what collapses variety.
  const poolStats = {
    total_candidates: candidates.length,
    same_focus_candidates: null,
    band_size: null,
    fresh_candidates: null,
    band_recipes: null,
    band_exemplars: null,
  }
  if (!diversityOn) {
    best = anchor
  } else {
    diversityApplied = true
    // Experience diversity competes ONLY among candidates that realize the SAME
    // focus as the anchor — identical primary target, capability, modality and
    // lane. This is the "hard filtering by recency among candidates sharing
    // target/capability/modality/lane" endorsed in Part H: the focus cannot
    // drift, only the exemplar and (equivalent) recipe within it may vary.
    //
    // "Realizes the anchor's target" means the candidate DECLARES that target as
    // a PRIMARY target — not that it happens to list it first. `primaries` keeps
    // the order of the authored `pedagogical_targets` array, which is an
    // authoring artifact: it changes no prerequisite, no score, and no evidence
    // attribution (plannedEvidenceFor keys on target_type / role, never on
    // position). Comparing primaries[0] to primaries[0] therefore split
    // genuinely interchangeable exemplars into different "focuses" and could
    // collapse the band to the anchor alone — measured on the authored packs in
    // 45% of real decisions, and the reason the same sentence came back while an
    // equally valid one sat unused. Membership, not position, is the fact.
    const sameFocus = (c) => c.primaries.includes(anchorTarget)
      && c.capability === anchor.capability
      && c.modality === anchor.modality
      && c.variant.lane === anchor.variant.lane
    // Within that focus, only candidates inside the pedagogically-acceptable
    // band may compete, so a clearly-weaker realization never wins for novelty.
    const bandFloor = bestScore * (1 - (diversity.acceptable_score_band ?? 0.15))
    const sameFocusPool = candidates.filter(sameFocus)
    let band = sameFocusPool.filter((c) => c.score >= bandFloor)
    if (!band.length) band = [anchor] // defensive: anchor always qualifies
    poolStats.same_focus_candidates = sameFocusPool.length
    poolStats.band_size = band.length

    // Recipe-streak control: monotony is measured PER FOCUS — consecutive
    // trailing activities of the anchor's recipe on the same capability /
    // modality / construction. Only that genuine repetition (completion →
    // completion → …) triggers a swap; unrelated recent recipes don't perturb
    // the choice. When the streak would exceed the cap and a valid equivalent
    // alternative recipe is in the band, prefer it (never changing focus/lane).
    const streakMax = diversity.recipe_streak_max ?? 2
    let streak = 0
    for (let i = history.length - 1; i >= 0; i--) {
      const h = history[i]
      if (h.recipe === anchor.recipe.recipe && h.capability === anchor.capability
        && h.modality === anchor.modality && h.construction_id === anchor.exemplar.construction_id) streak += 1
      else break
    }
    if (streak >= streakMax) {
      const alts = band.filter((c) => c.recipe.recipe !== anchor.recipe.recipe)
      if (alts.length) band = alts
    }

    // Recipe-SHARE control (§21/§22): the streak above only catches back-to-back
    // repeats over one construction. A recipe can still own a whole capability
    // while constructions rotate — the measured case where guided_production
    // took every controlled-production slot and word_order_reconstruction was
    // never served despite being runtime-executable and content-eligible. So
    // monotony is also read as a share of the recent activities of the SAME
    // (capability, modality); when it exceeds the cap and the band offers an
    // equivalent alternative, the alternative is preferred. Never a cadence:
    // no alternative in the band → nothing changes; focus is untouched.
    const shareWindow = diversity.recipe_share_window ?? 8
    const shareMax = diversity.recipe_share_max ?? 0.5
    const shareMin = diversity.recipe_share_min_observations ?? 3
    // Scoped to the CAPABILITY, not to (capability, modality): "I keep being
    // asked to produce the sentence from a model" is the same monotony whether
    // the last one was spoken or written, and a per-modality count barely
    // reaches 2 within a sitting. The ALTERNATIVE still comes from the band,
    // which is same-focus, so nothing crosses modalities in the actual choice.
    const domainHistory = history
      .filter((h) => h.capability === anchor.capability)
      .slice(-shareWindow)
    const anchorRecipeCount = domainHistory.filter((h) => h.recipe === anchor.recipe.recipe).length
    recipeShare = domainHistory.length ? anchorRecipeCount / domainHistory.length : 0
    if (anchorRecipeCount >= shareMin && recipeShare > shareMax) {
      const alts = band.filter((c) => c.recipe.recipe !== anchor.recipe.recipe)
      if (alts.length) { band = alts; recipeShareSwapApplied = true }
    }

    // Cross-session recency: if any acceptable realization is OUTSIDE the recency
    // window, restrict to those (never repeat a recent exemplar while a valid
    // fresh alternative exists). Otherwise LEAST-RECENT fallback over the band.
    const outside = band.filter((c) => !c._within_window)
    const pool = outside.length ? outside : band
    const leastRecentFallback = outside.length === 0
    poolStats.fresh_candidates = outside.length
    poolStats.band_recipes = [...new Set(band.map((c) => c.recipe.recipe))].sort()
    poolStats.band_exemplars = [...new Set(band.map((c) => c.exemplar.exemplar_id))].sort()

    // recency tier → pedagogical score → LEAST RECENT → context diversity →
    // deterministic seed.
    //
    // The window filter above is a FLOOR ("never repeat something seen inside
    // it"), not the whole policy. Once several candidates have cleared it they
    // are not equivalent to the learner: one may have been read last session and
    // another never at all — `interactions_since_seen` is Infinity for an
    // exemplar the learner has never met. Without the least-recent key below,
    // that distinction was computed, traced and then discarded, and the
    // realization fell through to the seeded hash — so a sentence the learner
    // had just seen was re-drawn as readily as a brand-new one. Score still
    // ranks first, so recency only ever orders pedagogically equal candidates
    // that already passed the acceptable band.
    const cmp = (a, b) => {
      if (leastRecentFallback && a._since_seen !== b._since_seen) return b._since_seen - a._since_seen
      if (a.score !== b.score) return b.score - a.score
      if (a._since_seen !== b._since_seen) return b._since_seen - a._since_seen
      if (a._context_repeat !== b._context_repeat) return a._context_repeat - b._context_repeat
      return 0
    }
    const sorted = pool.slice().sort(cmp)
    const topEquivalent = sorted.filter((c) => cmp(c, sorted[0]) === 0)
    best = seededTie(topEquivalent)
  }

  // The plan LEADS with the anchor's target. A diversity swap may land on an
  // exemplar that authors the same primary targets in a different order; the
  // target set, the planned evidence and every attribution are identical either
  // way (plannedEvidenceFor keys on target_type / role), but `primary_target` is
  // what the trajectory, the audits and the learner-facing "what am I training"
  // copy read. Letting it follow the winning exemplar's array order would make
  // the REPORTED focus flip on a swap that, by contract, never changes the
  // focus. Rotating the anchor's target to the front keeps the report stable and
  // leaves the remaining primaries as primaries.
  const anchorTargetIndex = best.primaryTargets.findIndex((t) => t.target_id === anchorTarget)
  const orderedPrimaryTargets = anchorTargetIndex > 0
    ? [
      best.primaryTargets[anchorTargetIndex],
      ...best.primaryTargets.filter((_, i) => i !== anchorTargetIndex),
    ]
    : best.primaryTargets

  const e = best.exemplar
  const sequence_index = history.length

  // Slice V2.19 — context_recognition presentation swap. When the chosen
  // activity is reading meaning_recognition and that exact shape has just
  // repeated (in-session monotony over the same construction), re-present the
  // SAME exemplar as the context_recognition shape: the learner reads the EN
  // sentence and picks the authored pt-BR situation. Target, exemplar, capability,
  // modality, lane, attribution and planned evidence are UNCHANGED — only the UI
  // varies — so the adaptive flow (and every long-horizon invariant) is intact.
  let contextSwapApplied = false
  if (diversityOn && best.recipe.recipe === 'meaning_recognition'
    && best.capability === 'comprehension' && best.modality === 'reading') {
    // Count only a run of the STANDARD shape (a context_recognition breaks the
    // run) so the swap ALTERNATES rather than persisting — meaning_recognition
    // stays the norm and context_recognition punctuates monotony.
    let cxStreak = 0
    for (let i = history.length - 1; i >= 0; i--) {
      const h = history[i]
      if (h.recipe === 'meaning_recognition'
        && h.capability === 'comprehension' && h.modality === 'reading'
        && h.construction_id === e.construction_id) cxStreak += 1
      else break
    }
    if (cxStreak >= (diversity.recipe_streak_max ?? 2)) {
      const cxOptions = buildContextOptionsV2(activePack, e, p.min_recognition_options)
      const cxRecipe = LESSON_RECIPES.find((r) => r.recipe === 'context_recognition')
      if (cxOptions && cxRecipe) {
        best = { ...best, recipe: cxRecipe, options: cxOptions }
        contextSwapApplied = true
      }
    }
  }

  const selectionPool = compatibleCandidates.filter(c => (contextSwapApplied ? c.recipe.recipe === 'meaning_recognition' && !!c.exemplar.context && c.capability === best.capability && c.modality === best.modality : tuple(c) === tuple(best)) && c.primaries.includes(anchorTarget))
  const unseenPool = selectionPool.filter(c => !seenTexts.has(c.exemplar.text_en))
  if (v3Enabled && v3Tuples.has(tuple(best))) {
    assertNoAvoidableLiteralRepeatV3({ selected: best, seenTexts, candidates: selectionPool, focus })
  }
  traceBase.cooldown_bypass = cooldownBypass && recentExemplars.includes(best.exemplar.exemplar_id)
  traceBase.supply_selection = {
    eligible_supply_count: new Set(selectionPool.map(c => c.exemplar.text_en)).size,
    unseen_supply_count: new Set(unseenPool.map(c => c.exemplar.text_en)).size,
    candidate_ids: [...new Set(selectionPool.map(c => c.exemplar.exemplar_id))],
    unseen_candidate_ids: [...new Set(unseenPool.map(c => c.exemplar.exemplar_id))],
    v3_eligible_count: new Set(selectionPool.filter(c => isV3(c.exemplar)).map(c => c.exemplar.realization_id)).size,
    v3_unseen_count: new Set(unseenPool.filter(c => isV3(c.exemplar)).map(c => c.exemplar.realization_id)).size,
    selection_reason: v3Enabled && v3Tuples.has(tuple(best)) ? 'strict_unseen_compatible_supply' : 'v2_selection',
  }

  // Per-activity presentation seed (Slice V2.19): session seed + sequence index
  // + exemplar id. Same input → same order; different session → may differ.
  const presentationSeed = `${seed}|${sequence_index}|${e.exemplar_id}`
  // Recognition options: preserve the authored set and the correct alternative,
  // only VARY the presentation order via a deterministic seeded shuffle so the
  // target is not structurally frozen at one index. option_id follows the
  // presented position; correct_option_id is re-derived from the shuffled set.
  if (best.options && diversityOn) {
    const shuffled = seededShuffle(best.options, `${presentationSeed}|options`)
      .map((o, i) => ({ ...o, option_id: `option:${i + 1}` }))
    best.options = shuffled
  }
  const support = {
    features: [...best.variant.features],
    derived_tier: deriveSupportTier({ features: best.variant.features, hint_count: 0 }),
  }
  const construction = resolveConstruction(e.construction_id)
  const presentation = buildPresentation({ recipe: best.recipe, exemplar: e, variant: best.variant, options: best.options, presentationSeed, diversityOn })
  if (best.recipe.recipe === 'fixed_element_completion' && construction) {
    presentation.masked_text_source.fixed_elements = [...(construction.fixed_elements || [])]
  }

  const trace = {
    ...traceBase,
    budget: { ...traceBase.budget, remaining_after: budgetRemaining - best.newRefs.length },
    tie_break: { seed },
    // Slice V2.19 diagnostics (product/engine only — never learner mastery).
    experience_diversity: {
      applied: diversityApplied,
      best_score: Math.round(bestScore * 1e6) / 1e6,
      candidate_score: best.score,
      score_delta: Math.round((bestScore - best.score) * 1e6) / 1e6,
      exemplar_within_recent_window: !!best._within_window,
      interactions_since_seen: best._since_seen === Infinity ? null : best._since_seen,
      context_repeat: best._context_repeat ?? 0,
      recent_window: recentWindow,
      context_recognition_swap: contextSwapApplied,
      // §21/§22 — recipe-share monotony control within the capability domain.
      recipe_share: Math.round(recipeShare * 1e6) / 1e6,
      recipe_share_swap: recipeShareSwapApplied,
      // V2.21 §9 — how many realizations existed BEFORE and AFTER the band.
      pool: { ...poolStats },
    },
    prerequisite_assessments: prereqByExemplar.get(e.exemplar_id) || [],
    score_breakdown: best.components,
    reasons: describeDecision(best, p),
  }

  const plan = {
    plan_version: ACTIVITY_PLAN_V2_VERSION,
    policy_version: p.policy_version,
    activity_id: `activity:${session.session_id}.${sequence_index}`,
    session_id: session.session_id,
    sequence_index,
    recipe: best.recipe.recipe,
    activity_kind: best.recipe.activity_kind,
    capability: best.capability,
    modality: best.modality,
    pack_id: activePackId,
    lexeme_id: activeLexemeId,
    lexeme_lemma: activeLexeme?.lemma ?? null,
    exemplar_id: e.exemplar_id,
    realization_id: e.realization_id ?? null,
    combinatorial_focus_id: e.focus_id ?? null,
    approval_status: e.approval_status ?? null,
    construction_id: e.construction_id,
    sense_ids: [...(e.sense_ids || [])],
    communicative_function_ids: [...(e.communicative_function_ids || [])],
    exposure_stage: e.exposure_stage,
    text_en: e.text_en,
    text_pt: e.text_pt,
    context: e.context,
    ...(isLicensedRealization(e) ? {
      licensed_realization: {
        slot_signature: e.slot_signature,
        provenance: e.provenance,
        eligible_recipes: [...(e.eligible_recipes || [])],
      },
    } : {}),
    // Fixed lexical elements of the construction, for a structural target-form
    // check on production (Slice V2.13/§20) — never string equality.
    construction_fixed_elements: construction?.fixed_elements ? [...construction.fixed_elements] : null,
    // Slice V2.14: authored semantic-assessment metadata drives the semantic
    // strategy (bridge). Exemplar-level wins over construction-level (§6).
    semantic_assessment: e.semantic_assessment ?? construction?.semantic_assessment ?? null,
    semantic_assessment_source: e.semantic_assessment
      ? `exemplar:${e.exemplar_id}`
      : (construction?.semantic_assessment ? `construction:${e.construction_id}` : null),
    primary_target: { target_type: orderedPrimaryTargets[0].target_type, target_id: orderedPrimaryTargets[0].target_id },
    secondary_targets: [
      ...orderedPrimaryTargets.slice(1).map((t) => ({ target_type: t.target_type, target_id: t.target_id, role: 'primary' })),
      ...getSecondaryTargets(e).map((t) => ({ target_type: t.target_type, target_id: t.target_id, role: 'secondary' })),
    ],
    support,
    new_item_refs: best.newRefs,
    presentation,
    response_contract: buildResponseContract({ recipe: best.recipe, exemplar: e, modality: best.modality, options: best.options }),
    planned_evidence: plannedEvidenceFor(best.recipe, e, best.capability, best.modality),
    selection_trace: trace,
  }

  return { ...baseDecision, status: 'activity', plan, trace }
}

// Human-readable (pt-BR) justification: the two heaviest weighted components.
function describeDecision(candidate, policy) {
  const labels = {
    need: 'lacuna no domínio treinado por esta atividade',
    retention: 'revisão de retenção vencida para a capacidade',
    progression: 'próximo passo da progressão curricular do pack',
    capability_gap: 'capacidade defasada em relação ao melhor domínio do alvo',
    ladder: 'degrau mais inicial da progressão recomendada',
    independence: 'pronto para praticar sem apoio',
    novelty: 'introduz item novo dentro do orçamento da sessão',
    diversity: 'variação de construção/modalidade na sessão',
    remediation: 'erro recente pede nova prática com apoio',
  }
  return Object.entries(candidate.components)
    .map(([k, v]) => ({ k, contribution: (policy.weights[k] ?? 0) * v }))
    .filter((x) => x.contribution > 0)
    .sort((a, b) => (b.contribution - a.contribution) || a.k.localeCompare(b.k))
    .slice(0, 2)
    .map((x) => labels[x.k])
}
