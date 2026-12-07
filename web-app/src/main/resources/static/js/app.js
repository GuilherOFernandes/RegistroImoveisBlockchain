'use strict';
(() => {
  const $ = (id) => document.getElementById(id);
  const page = document.body.dataset.page;
  const dateFormat = new Intl.DateTimeFormat('pt-BR', { dateStyle: 'medium', timeStyle: 'short' });
  const timeFormat = new Intl.DateTimeFormat('pt-BR', { hour: '2-digit', minute: '2-digit', second: '2-digit' });
  const currentId = new URLSearchParams(location.search).get('imovel') || '';
  const states = { VALIDA: 'Cadeia válida', RECUPERANDO: 'Recuperação em andamento', DESATUALIZADO: 'Cadeia desatualizada', DIVERGENTE: 'Divergência identificada', COORDENADOR_INDISPONIVEL: 'Coordenador indisponível', INTEGRIDADE_COMPROMETIDA: 'Integridade comprometida', RECUPERACAO_BLOQUEADA: 'Recuperação exige verificação', NAO_INFORMADO: 'Estado não informado pelo nó' };
  const messages = {
    DADOS_INVALIDOS: 'Revise os campos. Identificadores aceitam somente letras sem acento, números, hífen e underscore.',
    IMOVEL_DUPLICADO: 'Este identificador já está cadastrado. Consulte o imóvel ou utilize outro identificador.',
    IMOVEL_NAO_ENCONTRADO: 'Nenhum imóvel foi encontrado com este identificador.',
    PROPRIETARIO_INALTERADO: 'O novo proprietário deve ser diferente do proprietário atual.',
    CONFLITO_DE_OPERACAO: 'A operação não é compatível com o estado atual do imóvel. Consulte os registros antes de prosseguir.',
    FUNCAO_INCOMPATIVEL: 'A escrita não pôde ser atendida pelo coordenador. Consulte o estado da rede.',
    SEM_MAIORIA: 'Não houve confirmação por maioria. A proposta foi cancelada e a cadeia confirmada não foi alterada.',
    NOS_INDISPONIVEIS: 'Nenhum nó está disponível para esta consulta. A interface continua acessível; atualize os dados quando a rede retornar.',
    FALHA_DE_COMUNICACAO: 'Não foi possível consultar o nó dentro do prazo. Verifique o estado da rede.',
    CONSULTA_INCONCLUSIVA: 'O coordenador está indisponível e as réplicas podem estar desatualizadas. Não foi possível concluir esta consulta.',
    ESCRITA_INCONCLUSIVA: 'Não foi possível obter a confirmação do coordenador. A operação pode ter sido processada.',
    RESULTADO_INCERTO: 'Existe uma operação cujo resultado exige verificação. Ela pode ter sido confirmada.',
    OPERACAO_PENDENTE: 'Uma proposta anterior precisa ser resolvida antes de novas escritas.',
    CANCELAMENTO_PENDENTE: 'A proposta foi cancelada, mas a limpeza remota ainda exige resolução.',
    INTEGRIDADE_INVALIDA: 'O nó informou uma falha de integridade. Os dados não podem ser apresentados como válidos.',
    OPERACAO_INCONSISTENTE: 'O nó identificou uma inconsistência nas operações imobiliárias.',
    ERRO_NO_NO: 'O nó informou uma falha interna e não apresentou uma resposta confiável.',
    RESPOSTA_INVALIDA: 'A consulta não apresentou uma resposta válida. Nenhum dado foi presumido.',
    NOS_EM_INICIALIZACAO: 'Os nós estão sendo inicializados. Aguarde a verificação da rede.',
    ARMAZENAMENTO_INDISPONIVEL: 'O nó não concluiu a gravação durável e exige verificação.'
  };
  function el(tag, className, text) {
    const node = document.createElement(tag);
    if (className) node.className = className;
    if (text !== undefined && text !== null) node.textContent = String(text);
    return node;
  }
  function icon(name) {
    const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    svg.setAttribute('class', 'icon'); svg.setAttribute('aria-hidden', 'true');
    const use = document.createElementNS('http://www.w3.org/2000/svg', 'use'); use.setAttribute('href', `#i-${name}`); svg.append(use); return svg;
  }
  function link(text, href, className = 'text-link') { const a = el('a', className, text); a.href = href; return a; }
  function date(value) { const d = new Date(value); return Number.isNaN(d.getTime()) ? 'Data não informada' : dateFormat.format(d); }
  function timestamp(value) { const t = el('time', '', date(value)); t.dateTime = value; t.title = value; return t; }
  function now() { return timeFormat.format(new Date()); }
  function sourceText(source) { return source ? `Origem: ${source}` : 'Origem não informada'; }
  class ApiFailure extends Error {
    constructor(status, code, body = {}) { super(messages[code] || body.mensagem || 'Não foi possível concluir a solicitação.'); this.status = status; this.code = code; this.body = body; }
  }
  async function api(path, options = {}) {
    const write = options.method === 'POST';
    const controller = new AbortController(); const timer = setTimeout(() => controller.abort(), write ? 75000 : 35000);
    try {
      const response = await fetch(path, { ...options, headers: { Accept: 'application/json', ...(write ? { 'Content-Type': 'application/json; charset=utf-8' } : {}), ...options.headers }, signal: controller.signal, cache: 'no-store' });
      let body;
      try { body = await response.json(); } catch { throw new ApiFailure(503, write ? 'RESULTADO_INCERTO' : 'RESPOSTA_INVALIDA'); }
      if (!response.ok) throw new ApiFailure(response.status, body.codigo || 'RESPOSTA_INVALIDA', body);
      return { data: body, source: response.headers.get('X-Blockchain-Node'), status: response.status };
    } catch (error) {
      if (error instanceof ApiFailure) throw error;
      throw new ApiFailure(503, write ? 'ESCRITA_INCONCLUSIVA' : 'FALHA_DE_COMUNICACAO');
    } finally { clearTimeout(timer); }
  }
  function array(value) { if (!Array.isArray(value)) throw new ApiFailure(503, 'RESPOSTA_INVALIDA'); return value; }
  function notice(error, className = 'danger', title = 'Não foi possível carregar os dados') {
    const box = el('div', `notice ${className}`); box.setAttribute('role', 'status');
    box.append(el('strong', '', title), el('p', '', error.message));
    if (error.body?.propostaId) box.append(el('span', 'proposal-code', `Proposta: ${error.body.propostaId}`));
    return box;
  }
  function feedback(content) { const box = $('page-feedback'); box.hidden = false; box.className = content.className; box.replaceChildren(...content.childNodes); }
  function clearFeedback() { $('page-feedback').hidden = true; $('page-feedback').replaceChildren(); }
  function loadError(id, error) { const host = $(id); if (!host) return; const box = notice(error); box.classList.add('inline-error'); host.replaceChildren(box); host.setAttribute('aria-busy', 'false'); }
  function loading(id, text) { const host = $(id); if (!host) return; const row = el('div', 'loading'); row.append(el('span', 'spinner'), document.createTextNode(text)); host.replaceChildren(row); host.setAttribute('aria-busy', 'true'); }
  function busy(button, value, label) {
    if (!button) return;
    if (value) { if (!button._idleNodes) button._idleNodes = [...button.childNodes].map(node => node.cloneNode(true)); if (!button.dataset.original) button.dataset.original = button.textContent.trim(); button.disabled = true; button.replaceChildren(el('span', 'spinner'), document.createTextNode(label || 'Aguarde…')); }
    else { button.disabled = false; if (button._idleNodes) button.replaceChildren(...button._idleNodes.map(node => node.cloneNode(true))); else button.textContent = label || 'Enviar'; }
  }
  function empty(title, text, create = false) { const box = el('div', 'empty-state'); const symbol = el('span', 'empty-icon'); symbol.append(icon('building')); box.append(symbol, el('h2', '', title), el('p', '', text)); if (create) box.append(link('Cadastrar primeiro imóvel', '/imoveis/novo', 'button primary')); return box; }
  function metric(id, value, note, type = '') { if ($(id)) { $(id).textContent = value; $(id).className = id === 'metric-integrity' ? `metric-word ${type}` : type; } if ($(`${id}-note`)) $(`${id}-note`).textContent = note; }
  function actionLink(type, id, text) { const a = link('', `/${type}?imovel=${encodeURIComponent(id)}`, 'table-action'); a.title = `${text} de ${id}`; a.setAttribute('aria-label', `${text} de ${id}`); a.append(icon(type === 'historico' ? 'clock' : 'transfer')); return a; }
  let propertyData = [], propertiesReady = false;
  function propertyTable(items, limit = false) {
    const host = $('properties-data'); if (!host) return;
    host.setAttribute('aria-busy', 'false');
    if (!items.length) { host.replaceChildren(empty(propertyData.length ? 'Nenhum resultado para esta busca' : 'Nenhum imóvel cadastrado', propertyData.length ? 'Tente buscar por outro identificador, endereço ou proprietário.' : 'Os imóveis aparecerão aqui depois de um cadastro confirmado.', !propertyData.length)); return; }
    const table = el('table'); const thead = el('thead'); const hr = el('tr');
    ['Identificador', 'Endereço', 'Proprietário atual', 'Cadastro', 'Ações'].forEach(text => { const th = el('th', '', text); th.scope = 'col'; hr.append(th); }); thead.append(hr); table.append(thead);
    const body = el('tbody');
    (limit ? items.slice(0, 5) : items).forEach(item => {
      const tr = el('tr'); const id = el('td'); id.append(el('span', 'property-id', item.imovelId));
      const owner = el('td'); const row = el('span', 'owner-cell'); const initials = item.proprietario.split(/\s+/u).filter(Boolean).slice(0, 2).map(word => Array.from(word)[0]).join('').toLocaleUpperCase('pt-BR');
      row.append(el('span', 'avatar', initials), el('span', '', item.proprietario)); owner.append(row);
      const created = el('td'); created.append(timestamp(item.dataCadastro));
      const actions = el('td'); const group = el('div', 'table-actions'); group.append(actionLink('transferencia', item.imovelId, 'Transferir propriedade'), actionLink('historico', item.imovelId, 'Consultar histórico')); actions.append(group);
      tr.append(id, el('td', '', item.endereco), owner, created, actions); body.append(tr);
    }); table.append(body); const wrap = el('div', 'table-wrap'); wrap.append(table); host.replaceChildren(wrap);
  }
  async function loadProperties() {
    loading('properties-data', 'Consultando imóveis…');
    try {
      const result = await api('/api/properties'); propertyData = array(result.data).slice().sort((a, b) => Date.parse(b.dataCadastro) - Date.parse(a.dataCadastro) || a.imovelId.localeCompare(b.imovelId));
      propertiesReady = true; metric('metric-properties', propertyData.length, sourceText(result.source));
      if ($('properties-summary')) $('properties-summary').textContent = `${propertyData.length} ${propertyData.length === 1 ? 'imóvel confirmado' : 'imóveis confirmados'} · ${sourceText(result.source)}`;
      filterProperties();
    } catch (error) { propertyData = []; propertiesReady = false; metric('metric-properties', '—', 'Consulta indisponível'); if ($('properties-summary')) $('properties-summary').textContent = 'Não foi possível consultar os registros.'; if ($('property-count')) $('property-count').textContent = ''; loadError('properties-data', error); }
  }
  function filterProperties() { if (!propertiesReady) return; const query = $('property-search')?.value.trim().toLocaleLowerCase('pt-BR') || ''; const items = propertyData.filter(item => [item.imovelId, item.endereco, item.proprietario].some(value => value.toLocaleLowerCase('pt-BR').includes(query))); if ($('property-count')) $('property-count').textContent = `${items.length} ${items.length === 1 ? 'imóvel' : 'imóveis'}`; propertyTable(items, page === 'inicio'); }
  let nodesLoading = false;
  async function loadNodes() {
    if (nodesLoading) return; nodesLoading = true;
    try {
      const result = await api('/api/nodes'); const nodes = array(result.data);
      if (nodes.length !== 3 || nodes.some(node => typeof node.disponivel !== 'boolean')) throw new ApiFailure(503, 'RESPOSTA_INVALIDA');
      const count = nodes.filter(node => node.disponivel).length;
      metric('metric-nodes', `${count} / ${nodes.length}`, count === 0 ? 'Nenhum nó disponível' : 'Nós com consultas disponíveis', count === 0 ? 'text-danger' : '');
      const cards = nodes.map(node => {
        const card = el('article', 'node-card'); const top = el('div', 'node-card-top'); const symbol = el('span', 'node-symbol'); symbol.append(icon(node.role === 'COORDENADOR' ? 'nodes' : 'block'));
        const badge = el('span', `badge ${node.disponivel ? 'success' : 'danger'}`); badge.append(el('span', 'status-dot'), document.createTextNode(node.disponivel ? 'Disponível' : 'Indisponível'));
        top.append(symbol, badge); card.append(top, el('h3', 'node-title', node.nodeId), el('p', 'node-role', node.role === 'COORDENADOR' ? 'Coordenador' : 'Réplica'));
        const state = el('p', 'node-state', states[node.estado] || states.NAO_INFORMADO);
        if (node.estado === 'INTEGRIDADE_COMPROMETIDA') state.classList.add('text-danger'); else if (node.estado && !['VALIDA', 'NAO_INFORMADO'].includes(node.estado)) state.classList.add('text-warning');
        card.append(state); return card;
      }); $('nodes-data')?.replaceChildren(...cards); $('nodes-data')?.setAttribute('aria-busy', 'false');
      if ($('nodes-updated')) $('nodes-updated').textContent = `Consultado às ${now()} · atualização periódica de 15 segundos.`;
    } catch (error) { metric('metric-nodes', '—', 'Monitoramento indisponível'); loadError('nodes-data', error); if ($('nodes-updated')) $('nodes-updated').textContent = 'A última consulta ao monitoramento falhou.'; }
    finally { nodesLoading = false; }
  }
  async function integrity(dashboard = false) {
    const button = $('validate-chain'); if (button) busy(button, true, 'Verificando…');
    if (!dashboard) { $('validation-data').className = 'validation-result'; $('validation-data').replaceChildren(el('p', '', 'Consultando a rede e verificando a cadeia…')); }
    try {
      const result = await api('/api/blockchain/validate');
      if (result.data.valid !== true) throw new ApiFailure(500, 'INTEGRIDADE_INVALIDA', { validacao: result.data });
      metric('metric-integrity', 'Válida', sourceText(result.source), 'text-success');
      if (!dashboard) {
        const host = $('validation-data'); host.className = 'validation-result success'; host.replaceChildren(el('h3', '', 'Blockchain válida'), el('p', '', result.data.message), el('p', 'result-meta', `${sourceText(result.source)} · verificada às ${now()}`));
      }
    } catch (error) {
      const invalid = ['INTEGRIDADE_INVALIDA', 'OPERACAO_INCONSISTENTE'].includes(error.code);
      metric('metric-integrity', invalid ? 'Falha' : 'Indisponível', invalid ? 'A cadeia exige verificação' : 'Não foi possível verificar', invalid ? 'text-danger' : 'text-warning');
      if (!dashboard) {
        const detail = error.body?.validacao; const host = $('validation-data'); host.className = `validation-result ${invalid ? 'danger' : ''}`;
        host.replaceChildren(el('h3', '', invalid ? 'Falha de integridade' : 'Verificação indisponível'), el('p', '', detail?.message || error.body?.mensagem || error.message));
        if (invalid) host.append(el('p', '', Number.isInteger(detail?.blockIndex) ? `Bloco afetado: ${detail.blockIndex}.` : 'Índice do bloco não informado pela API.'));
        host.append(el('p', 'result-meta', `Última tentativa às ${now()}`));
      }
    } finally { if (button) busy(button, false); }
  }
  async function blockCount() { try { const result = await api('/api/blockchain'); metric('metric-blocks', array(result.data).length, `${sourceText(result.source)} · inclui o gênese`); } catch { metric('metric-blocks', '—', 'Consulta indisponível'); } }
  async function copy(value) {
    const host = $('copy-feedback');
    try {
      if (navigator.clipboard?.writeText) await navigator.clipboard.writeText(value);
      else { const input = el('textarea'); input.value = value; input.style.position = 'fixed'; input.style.opacity = '0'; document.body.append(input); input.select(); const ok = document.execCommand('copy'); input.remove(); if (!ok) throw new Error('copy'); }
      host.textContent = 'Hash completo copiado.';
    } catch { host.textContent = 'Não foi possível copiar. Selecione o hash completo e copie manualmente.'; }
    host.hidden = false; clearTimeout(copy.timer); copy.timer = setTimeout(() => { host.hidden = true; }, 4000);
  }
  function hashRow(label, value) {
    const row = el('div', 'hash-row'); const text = el('div', 'hash-text'); text.append(el('small', '', label), el('code', '', value));
    const button = el('button', 'icon-button'); button.type = 'button'; button.title = `Copiar ${label.toLocaleLowerCase('pt-BR')} completo`; button.setAttribute('aria-label', button.title); button.append(icon('copy')); button.addEventListener('click', () => copy(value)); row.append(text, button); return row;
  }
  async function loadChain() {
    loading('chain-data', 'Consultando blockchain…');
    try {
      const result = await api('/api/blockchain'); const blocks = array(result.data);
      $('chain-summary').textContent = `${blocks.length} ${blocks.length === 1 ? 'bloco confirmado' : 'blocos confirmados'} · ${sourceText(result.source)} · horários locais`;
      const cards = blocks.map(block => {
        const genesis = block.index === 0; const card = el('article', `panel block-card ${genesis ? 'genesis' : ''}`); const top = el('div', 'block-heading'); const title = el('h2', '', `Bloco #${block.index}`); title.prepend(icon('block'));
        const operation = genesis ? 'Gênese' : block.data.operacao === 'CADASTRO' ? 'Cadastro' : 'Transferência'; title.append(el('span', 'badge neutral', operation)); top.append(title, timestamp(block.timestamp));
        const body = el('div', 'block-body'); const detail = el('details', 'block-data'); detail.open = true; detail.append(el('summary', '', genesis ? 'Dados do bloco gênese' : 'Dados da operação'), el('pre', '', JSON.stringify(block.data, null, 2)));
        body.append(detail, hashRow('Hash anterior', block.previousHash), hashRow('Hash atual', block.hash)); card.append(top, body); return card;
      }); $('chain-data').replaceChildren(...cards); $('chain-data').setAttribute('aria-busy', 'false');
    } catch (error) { $('chain-summary').textContent = 'A cadeia não pôde ser consultada.'; loadError('chain-data', error); }
  }
  function fieldValues(form) {
    const values = Object.fromEntries(new FormData(form));
    for (const input of form.querySelectorAll('input[required]')) { input.setCustomValidity(input.value.trim() ? '' : 'Preencha este campo.'); input.addEventListener('input', () => input.setCustomValidity(''), { once: true }); }
    if (!form.reportValidity()) return null;
    return Object.fromEntries(Object.entries(values).map(([key, value]) => [key, value.trim()]));
  }
  function confirmed(result, expected) {
    const data = result.data;
    if (result.status !== expected || !Number.isInteger(data.bloco?.index) || data.bloco.index < 1 || !/^[0-9a-f]{64}$/.test(data.bloco.hash || '') || data.propostaId !== data.bloco.hash || !data.imovel?.imovelId || !data.imovel.proprietario) throw new ApiFailure(503, 'RESULTADO_INCERTO');
    return data;
  }
  function writeSuccess(data, title) {
    const box = el('div', 'notice success'); box.append(el('strong', '', title), el('p', '', `Imóvel ${data.imovel.imovelId}. Operação confirmada por maioria no bloco #${data.bloco.index}.`));
    box.append(el('span', 'proposal-code', `Hash: ${data.bloco.hash}`)); const actions = el('div', 'button-row'); actions.append(link('Consultar histórico', `/historico?imovel=${encodeURIComponent(data.imovel.imovelId)}`), link('Ver imóveis', '/imoveis')); box.append(actions); feedback(box);
  }
  function writeFailure(error, id) {
    const uncertain = error.status >= 500 && !['SEM_MAIORIA', 'CONFIRMACAO_INDISPONIVEL', 'NOS_EM_INICIALIZACAO'].includes(error.code);
    const box = notice(error, uncertain ? 'warning' : 'danger', uncertain ? 'A operação exige verificação' : 'Operação não concluída');
    if (uncertain) box.append(el('p', '', 'Não reenvie a solicitação antes de consultar os imóveis e o histórico. Nenhuma escrita será repetida automaticamente.'));
    const actions = el('div', 'button-row'); actions.append(link('Consultar imóveis', '/imoveis')); if (/^[A-Za-z0-9_-]+$/.test(id)) actions.append(link('Consultar histórico', `/historico?imovel=${encodeURIComponent(id)}`)); box.append(actions); feedback(box); return uncertain;
  }
  function initRegistration() {
    const form = $('register-form'); const button = form.querySelector('[type=submit]'); let submitting = false, locked = false;
    $('property-id').addEventListener('blur', event => { event.target.value = event.target.value.trim().toUpperCase(); });
    form.addEventListener('submit', async event => {
      event.preventDefault(); if (submitting || locked) return; const values = fieldValues(form); if (!values) return;
      submitting = true; clearFeedback(); busy(button, true, 'Aguardando confirmação…');
      try { const data = confirmed(await api('/api/properties', { method: 'POST', body: JSON.stringify(values) }), 201); form.reset(); writeSuccess(data, 'Imóvel cadastrado com sucesso'); }
      catch (error) { locked = writeFailure(error, values.imovelId); }
      finally { submitting = false; busy(button, false); button.disabled = locked; }
    });
  }
  let transferItems = [];
  function showCurrent() {
    const item = transferItems.find(value => value.imovelId === $('transfer-property').value); const host = $('transfer-current'); host.hidden = !item; host.replaceChildren(); if (!item) return;
    host.append(el('div', 'selected-label', 'PROPRIETÁRIO ATUAL'), el('strong', '', item.proprietario), el('p', '', item.endereco));
  }
  async function initTransfer() {
    const form = $('transfer-form'); const select = $('transfer-property'); const button = form.querySelector('[type=submit]'); const dialog = $('transfer-dialog'); let pending = null, submitting = false, locked = false;
    select.addEventListener('change', showCurrent);
    try {
      const result = await api('/api/properties'); transferItems = array(result.data);
      select.replaceChildren(new Option(transferItems.length ? 'Selecione um imóvel' : 'Nenhum imóvel cadastrado', ''));
      transferItems.forEach(item => select.add(new Option(`${item.imovelId} — ${item.endereco}`, item.imovelId)));
      select.disabled = !transferItems.length; button.disabled = !transferItems.length;
      if (transferItems.some(item => item.imovelId === currentId)) select.value = currentId;
      showCurrent();
      if (!transferItems.length) feedback(notice(new Error('Cadastre um imóvel antes de transferir a propriedade.'), '', 'Nenhum imóvel cadastrado'));
    } catch (error) { select.replaceChildren(new Option('Não foi possível consultar os imóveis', '')); feedback(notice(error)); }
    form.addEventListener('submit', async event => {
      event.preventDefault(); if (submitting || locked || select.disabled) return; const values = fieldValues(form); if (!values) return;
      submitting = true; busy(button, true, 'Consultando proprietário…'); clearFeedback();
      try {
        transferItems = array((await api('/api/properties')).data); const item = transferItems.find(value => value.imovelId === values.imovelId);
        if (!item) throw new ApiFailure(404, 'IMOVEL_NAO_ENCONTRADO'); showCurrent(); pending = { id: item.imovelId, owner: values.novoProprietario };
        const dl = el('dl'); [['Imóvel', item.imovelId], ['Endereço', item.endereco], ['Proprietário atual', item.proprietario], ['Novo proprietário', pending.owner]].forEach(([label, value]) => dl.append(el('dt', '', label), el('dd', '', value)));
        $('transfer-review').replaceChildren(dl); dialog.showModal();
      } catch (error) { feedback(notice(error)); }
      finally { submitting = false; busy(button, false); }
    });
    $('cancel-transfer').addEventListener('click', () => { pending = null; dialog.close(); });
    dialog.addEventListener('cancel', () => { pending = null; });
    $('confirm-transfer').addEventListener('click', async () => {
      if (!pending || submitting || locked) return; const operation = pending; pending = null; dialog.close(); submitting = true; busy(button, true, 'Aguardando confirmação…');
      try {
        const data = confirmed(await api(`/api/properties/${encodeURIComponent(operation.id)}/transfer`, { method: 'POST', body: JSON.stringify({ novoProprietario: operation.owner }) }), 200);
        transferItems = transferItems.map(item => item.imovelId === data.imovel.imovelId ? data.imovel : item); $('new-owner').value = ''; showCurrent(); writeSuccess(data, 'Propriedade transferida com sucesso');
      } catch (error) { locked = writeFailure(error, operation.id); }
      finally { submitting = false; busy(button, false); button.disabled = locked; }
    });
  }
  async function history(id) {
    loading('history-data', 'Consultando histórico…'); const button = $('history-form').querySelector('[type=submit]'); busy(button, true, 'Consultando…');
    try {
      const result = await api(`/api/properties/${encodeURIComponent(id)}/history`); const items = array(result.data).slice().sort((a, b) => a.indiceBloco - b.indiceBloco);
      if (!items.length) throw new ApiFailure(503, 'RESPOSTA_INVALIDA');
      const overview = el('div', 'panel history-overview'); [['Imóvel', items[0].imovelId], ['Proprietário atual', items[items.length - 1].proprietarioResultante], ['Operações no histórico', items.length]].forEach(([label, value]) => { const item = el('div'); item.append(el('small', '', label), el('strong', '', value)); overview.append(item); });
      const timeline = el('div', 'timeline');
      items.forEach(item => {
        const transfer = item.operacao === 'TRANSFERENCIA'; const entry = el('article', 'timeline-entry'); const marker = el('span', 'timeline-icon'); marker.append(icon(transfer ? 'transfer' : 'plus')); const card = el('div', 'panel timeline-card'); const top = el('div', 'timeline-top'); top.append(el('span', 'badge neutral', `${transfer ? 'Transferência' : 'Cadastro'} · bloco #${item.indiceBloco}`), timestamp(item.dataHora));
        const owners = el('div', 'owner-change');
        if (transfer) { const previous = el('div'); previous.append(el('small', '', 'Proprietário anterior'), el('strong', '', item.proprietarioAnterior)); owners.append(previous, icon('arrow')); }
        const current = el('div'); current.append(el('small', '', transfer ? 'Novo proprietário' : 'Proprietário registrado'), el('strong', '', item.proprietarioResultante)); owners.append(current);
        card.append(top, owners, hashRow('Hash do bloco', item.hashBloco)); entry.append(marker, card); timeline.append(entry);
      });
      const origin = el('p', 'muted', `${sourceText(result.source)} · ordem dos blocos confirmados · horários locais`); origin.style.marginBottom = '20px'; $('history-data').replaceChildren(overview, origin, timeline); $('history-data').setAttribute('aria-busy', 'false');
      const url = new URL(location.href); url.searchParams.set('imovel', items[0].imovelId); window.history.replaceState(null, '', url);
    } catch (error) { loadError('history-data', error); }
    finally { busy(button, false); }
  }
  function initHistory() {
    $('history-id').value = currentId; $('history-id').addEventListener('blur', event => { event.target.value = event.target.value.trim().toUpperCase(); });
    $('history-form').addEventListener('submit', event => { event.preventDefault(); if ($('history-form').reportValidity()) history($('history-id').value.trim()); });
    if (currentId && /^[A-Za-z0-9_-]+$/.test(currentId)) history(currentId);
  }
  async function refresh() {
    const button = $('refresh-page'); if (button?.disabled) return; busy(button, true, 'Atualizando…');
    try {
      if (page === 'inicio') await Promise.allSettled([loadProperties(), blockCount(), integrity(true), loadNodes()]);
      else if (page === 'imoveis') await loadProperties(); else if (page === 'blockchain') await loadChain(); else if (page === 'nos') await loadNodes();
    } finally { busy(button, false); }
  }
  $('menu-toggle')?.addEventListener('click', () => { const open = !$('sidebar').classList.contains('open'); $('sidebar').classList.toggle('open', open); $('menu-toggle').setAttribute('aria-expanded', String(open)); $('menu-backdrop').hidden = !open; });
  $('menu-backdrop')?.addEventListener('click', () => { $('sidebar').classList.remove('open'); $('menu-toggle').setAttribute('aria-expanded', 'false'); $('menu-backdrop').hidden = true; });
  document.addEventListener('keydown', event => { if (event.key === 'Escape' && $('sidebar').classList.contains('open')) $('menu-backdrop').click(); });
  $('refresh-page')?.addEventListener('click', refresh); $('property-search')?.addEventListener('input', filterProperties); $('validate-chain')?.addEventListener('click', () => integrity());
  if (page === 'cadastro') initRegistration(); else if (page === 'transferencia') initTransfer(); else if (page === 'historico') initHistory(); else refresh();
  if (page === 'inicio' || page === 'nos') {
    let timer; const poll = async () => { if (document.hidden) return; await loadNodes(); clearTimeout(timer); timer = setTimeout(poll, 15000); };
    timer = setTimeout(poll, 15000); document.addEventListener('visibilitychange', () => { clearTimeout(timer); if (!document.hidden) poll(); });
    window.addEventListener('pagehide', () => clearTimeout(timer));
  }
})();