<script setup>
defineProps({ references: { type: Array, required: true } })
</script>

<template>
  <details v-if="references.length" class="knowledge-references">
    <summary>查看参考资料（{{ references.length }}）</summary>
    <blockquote v-for="(reference, index) in references" :key="reference.chunkId + ':' + index">
      <strong>{{ reference.source }}</strong><p class="preserve">{{ reference.excerpt }}</p>
    </blockquote>
  </details>
</template>
