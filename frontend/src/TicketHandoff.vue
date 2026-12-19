<script setup>
import KnowledgeReferences from './KnowledgeReferences.vue'

defineProps({ snapshot: { type: Object, required: true } })
</script>

<template>
  <div class="handoff-fields">
    <div><h3>原问题</h3><p class="preserve">{{ snapshot.question }}</p></div>
    <div v-if="snapshot.aiAdvice"><h3>AI 建议</h3><p class="preserve">{{ snapshot.aiAdvice }}</p></div>
    <div v-if="snapshot.attemptedSteps">
      <h3>用户实际尝试和结果</h3><p class="preserve">{{ snapshot.attemptedSteps }}</p>
    </div>
    <div v-if="snapshot.unresolvedPoints">
      <h3>仍未解决的问题</h3><p class="preserve">{{ snapshot.unresolvedPoints }}</p>
    </div>
    <KnowledgeReferences :references="snapshot.references" />
  </div>
</template>
