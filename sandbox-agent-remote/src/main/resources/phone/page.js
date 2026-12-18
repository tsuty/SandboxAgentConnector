/*
 * The phone page of Sandbox Agent Remote (docs/development/REMOTE_COMPANION.md §7).
 *
 * Views, by the fragment of the address:
 *
 *     (none)              the open projects
 *     #p=<project>        the chat tabs of a project
 *     #p=<project>&t=<n>  a chat: its transcript, the prompt field, Send / Stop
 *
 * The transcript is drawn by the transcript script of the tool window (transcript.js, loaded after
 * this one): this script installs window.transcriptHost before it runs, hands it the batches of the
 * stream with window.transcript.apply, and sends the answers it produces to /api/action. Plain
 * JavaScript, no build step; the page is not a secure context (plain HTTP), so no clipboard API.
 */
(function () {
    'use strict';

    var body = document.body;
    var barTitle = document.getElementById('bar-title');
    var barSubtitle = document.getElementById('bar-subtitle');
    var backButton = document.getElementById('back');
    var message = document.getElementById('message');
    var projectList = document.getElementById('project-list');
    var tabList = document.getElementById('tab-list');
    var prompt = document.getElementById('prompt');
    var sendButton = document.getElementById('send');
    var stopButton = document.getElementById('stop');

    /** Font tokens of the IDE: the phone keeps its own fonts (page.css). */
    var FONT_TOKENS = ['--ra-font', '--ra-font-size', '--ra-small-size', '--ra-mono-font', '--ra-mono-size'];
    /** How often the lists are read again while they are on screen. */
    var LIST_REFRESH_MS = 5000;
    /** Reconnections of a chat in a row before the page gives up. */
    var MAX_RECONNECTS = 5;

    var RESULT_TEXT = {
        TURN_RUNNING: 'A turn is running',
        NO_TURN: 'No turn is running',
        NOT_READY: 'The chat is not connected',
        EMPTY: 'The prompt is empty',
        TAB_GONE: 'The chat was closed in the IDE',
        ALREADY_ANSWERED: 'Already answered',
        INVALID: 'Not accepted'
    };

    /** What is on screen: {name, project, tab}. */
    var view = {name: 'message'};
    var stream = null;
    var reconnects = 0;
    var listTimer = null;
    var disconnected = false;

    // ---------------------------------------------------------------- the server

    function request(method, path, payload) {
        var options = {method: method, credentials: 'same-origin', headers: {}};
        if (payload !== undefined) {
            options.headers['Content-Type'] = 'application/json';
            options.body = JSON.stringify(payload);
        }
        return fetch(path, options).catch(function (error) {
            // The server cannot be reached: it was stopped, or the phone left the network.
            disconnect();
            throw error;
        }).then(function (response) {
            if (response.status === 401) {
                disconnect('This phone is not paired (any more).\nOpen Smartphone Access in the IDE and scan its code.');
                throw new Error('not paired');
            }
            return response.json().then(function (json) {
                if (!response.ok) throw new Error((json && json.error) || ('HTTP ' + response.status));
                return json;
            });
        });
    }

    /** The server stopped, or the session ended: nothing works any more until a new pairing. */
    function disconnect(text) {
        if (disconnected) return;
        disconnected = true;
        closeStream();
        stopListRefresh();
        showMessage(text || 'Disconnected.\nSmartphone access was stopped in the IDE.', true);
    }

    // ---------------------------------------------------------------- views

    function setView(name, title, subtitle) {
        view.name = name;
        body.className = 'view-' + name;
        barTitle.textContent = title || 'Sandbox Agent';
        barSubtitle.textContent = subtitle || '';
        backButton.hidden = name === 'projects' || name === 'message';
    }

    function showMessage(text, error) {
        setView('message');
        message.textContent = text;
        message.className = error ? 'message message--error' : 'message';
    }

    function toast(text) {
        if (window.transcript) window.transcript.apply([{type: 'toast', text: text}]);
    }

    function route() {
        if (disconnected) return;
        closeStream();
        stopListRefresh();
        var params = parseFragment();
        if (params.p && params.t) {
            openChat(params.p, Number(params.t));
        } else if (params.p) {
            showTabs(params.p);
        } else {
            showProjects();
        }
    }

    function parseFragment() {
        var params = {};
        location.hash.replace(/^#/, '').split('&').forEach(function (pair) {
            if (!pair) return;
            var index = pair.indexOf('=');
            if (index < 0) return;
            try {
                params[decodeURIComponent(pair.slice(0, index))] = decodeURIComponent(pair.slice(index + 1));
            } catch (ignored) {
                // A malformed fragment is no view.
            }
        });
        return params;
    }

    function go(params) {
        var parts = [];
        if (params.p) parts.push('p=' + encodeURIComponent(params.p));
        if (params.t != null) parts.push('t=' + encodeURIComponent(String(params.t)));
        location.hash = parts.join('&');
    }

    backButton.addEventListener('click', function () {
        if (view.name === 'chat') go({p: view.project});
        else go({});
    });

    window.addEventListener('hashchange', route);

    function startListRefresh(load) {
        stopListRefresh();
        listTimer = window.setInterval(load, LIST_REFRESH_MS);
    }

    function stopListRefresh() {
        if (listTimer) window.clearInterval(listTimer);
        listTimer = null;
    }

    // ---------------------------------------------------------------- projects

    function showProjects() {
        var load = function () {
            request('GET', '/api/projects').then(function (json) {
                if (view.name !== 'projects') return;
                renderProjects(json.projects || []);
            }).catch(function () { /* the next refresh tries again */ });
        };
        setView('projects', 'Projects');
        load();
        startListRefresh(load);
    }

    function renderProjects(projects) {
        projectList.textContent = '';
        if (!projects.length) {
            projectList.appendChild(empty('No project is open in the IDE.'));
            return;
        }
        projects.forEach(function (project) {
            var detail = project.hasConnectedTab ? '' : 'No connected chat';
            var item = listItem(project.name, detail, null, function () { go({p: project.id}); });
            item.querySelector('button').disabled = !project.hasConnectedTab;
            projectList.appendChild(item);
        });
    }

    // ---------------------------------------------------------------- tabs

    function showTabs(projectId) {
        var load = function () {
            Promise.all([request('GET', '/api/projects'), request('GET', '/api/tabs?project=' + encodeURIComponent(projectId))])
                .then(function (results) {
                    if (view.name !== 'tabs' || view.project !== projectId) return;
                    var project = (results[0].projects || []).filter(function (p) { return p.id === projectId; })[0];
                    barTitle.textContent = project ? project.name : 'Project';
                    renderTabs(results[1].tabs || []);
                }).catch(function () { /* the next refresh tries again */ });
        };
        setView('tabs', 'Project', 'Chats');
        view.project = projectId;
        load();
        startListRefresh(load);
    }

    function renderTabs(tabs) {
        tabList.textContent = '';
        if (!tabs.length) {
            tabList.appendChild(empty('No connected chat in this project.'));
            return;
        }
        tabs.forEach(function (tab) {
            tabList.appendChild(listItem(tab.title, tab.agentName, badge(tab), function () {
                go({p: tab.project, t: tab.tab});
            }));
        });
    }

    function badge(tab) {
        if (tab.awaitingAnswer) return {text: 'Waiting for you', attention: true};
        if (tab.turnRunning) return {text: 'Running'};
        if (tab.state !== 'READY') return {text: tab.state.charAt(0) + tab.state.slice(1).toLowerCase()};
        return null;
    }

    function listItem(title, detail, mark, onClick) {
        var li = document.createElement('li');
        var button = document.createElement('button');
        button.type = 'button';
        button.className = 'list-item';
        var titleNode = document.createElement('span');
        titleNode.className = 'list-item-title';
        titleNode.textContent = title;
        if (mark) {
            var badgeNode = document.createElement('span');
            badgeNode.className = mark.attention ? 'badge badge--attention' : 'badge';
            badgeNode.textContent = mark.text;
            titleNode.appendChild(badgeNode);
        }
        button.appendChild(titleNode);
        if (detail) {
            var detailNode = document.createElement('span');
            detailNode.className = 'list-item-detail';
            detailNode.textContent = detail;
            button.appendChild(detailNode);
        }
        button.addEventListener('click', onClick);
        li.appendChild(button);
        return li;
    }

    function empty(text) {
        var li = document.createElement('li');
        li.className = 'list-empty';
        li.textContent = text;
        return li;
    }

    // ---------------------------------------------------------------- a chat

    function openChat(projectId, tabId) {
        setView('chat', 'Chat');
        view.project = projectId;
        view.tab = tabId;
        setRunning(false);
        if (window.transcript) window.transcript.reset();
        refreshTab();
        connect();
    }

    /** The title and the turn state of the chat on screen, from the tab list. */
    function refreshTab() {
        var projectId = view.project;
        var tabId = view.tab;
        request('GET', '/api/tabs?project=' + encodeURIComponent(projectId)).then(function (json) {
            applyTabs(json.tabs || [], projectId, tabId);
        }).catch(function () { /* the stream tells */ });
    }

    function applyTabs(tabs, projectId, tabId) {
        if (view.name !== 'chat' || view.project !== projectId || view.tab !== tabId) return;
        var tab = tabs.filter(function (t) { return t.tab === tabId; })[0];
        if (!tab) return;
        barTitle.textContent = tab.title;
        barSubtitle.textContent = tab.agentName + (tab.state === 'READY' ? '' : ' — ' + tab.state.toLowerCase());
        setRunning(tab.turnRunning);
    }

    function setRunning(running) {
        sendButton.hidden = running;
        stopButton.hidden = !running;
    }

    function connect() {
        var projectId = view.project;
        var tabId = view.tab;
        var source = new EventSource('/api/stream?project=' + encodeURIComponent(projectId) + '&tab=' + tabId);
        stream = source;
        source.addEventListener('transcript', function (event) {
            reconnects = 0;
            if (window.transcript) window.transcript.apply(withoutFonts(JSON.parse(event.data)));
        });
        source.addEventListener('tabs', function (event) {
            applyTabs(JSON.parse(event.data).tabs || [], projectId, tabId);
        });
        source.addEventListener('closed', function (event) {
            closeStream();
            var reason = JSON.parse(event.data).reason;
            if (reason === 'FELL_BEHIND') {
                connect();
            } else {
                toast(RESULT_TEXT.TAB_GONE);
                go({p: projectId});
            }
        });
        source.onerror = function () {
            if (stream !== source) return;
            closeStream();
            recover(projectId, tabId);
        };
    }

    /**
     * The stream broke (the screen was off, the network dropped): when the session still works
     * the chat is opened again — the whole transcript comes anew — otherwise the page gives up.
     */
    function recover(projectId, tabId) {
        if (++reconnects > MAX_RECONNECTS) {
            disconnect();
            return;
        }
        request('GET', '/api/projects').then(function () {
            window.setTimeout(function () {
                if (view.name === 'chat' && view.project === projectId && view.tab === tabId && !stream) connect();
            }, 1000 * reconnects);
        }).catch(function () {
            disconnect();
        });
    }

    function closeStream() {
        if (stream) stream.close();
        stream = null;
    }

    function withoutFonts(events) {
        (events || []).forEach(function (event) {
            if (event && event.type === 'theme' && event.tokens) {
                FONT_TOKENS.forEach(function (name) { delete event.tokens[name]; });
            }
        });
        return events;
    }

    function act(path, payload, after) {
        return request('POST', path, payload).then(function (json) {
            if (json.result === 'DONE') {
                if (after) after();
            } else if (json.result === 'TAB_GONE') {
                toast(RESULT_TEXT.TAB_GONE);
                go({p: view.project});
            } else {
                toast(RESULT_TEXT[json.result] || json.result);
            }
            return json.result;
        }).catch(function (error) {
            if (!disconnected) toast(error.message || 'Failed');
        });
    }

    sendButton.addEventListener('click', function () {
        var text = prompt.value;
        if (!text.trim()) return;
        sendButton.disabled = true;
        act('/api/prompt', {project: view.project, tab: view.tab, text: text}, function () {
            prompt.value = '';
            resizePrompt();
            setRunning(true);
            if (window.transcript) window.transcript.scrollToBottom();
        }).then(function () { sendButton.disabled = false; });
    });

    stopButton.addEventListener('click', function () {
        act('/api/stop', {project: view.project, tab: view.tab});
    });

    function resizePrompt() {
        prompt.style.height = 'auto';
        prompt.style.height = prompt.scrollHeight + 2 + 'px';
    }

    prompt.addEventListener('input', resizePrompt);

    // ---------------------------------------------------------------- the transcript's actions

    /** Only what answers the agent goes to the IDE; links do nothing on the phone. */
    var ANSWERS = {permission: true, elicitation: true, submitChoices: true};

    window.transcriptHost = function (json) {
        var action;
        try {
            action = JSON.parse(json);
        } catch (ignored) {
            return;
        }
        if (action.type === 'copyText') {
            copy(action.text || '');
        } else if (ANSWERS[action.type] && view.name === 'chat') {
            act('/api/action', {project: view.project, tab: view.tab, action: action});
        }
    };

    /** Without a secure context there is no clipboard API: the old way, through a selection. */
    function copy(text) {
        var area = document.createElement('textarea');
        area.value = text;
        area.setAttribute('readonly', '');
        area.style.position = 'fixed';
        area.style.top = '-1000px';
        body.appendChild(area);
        area.select();
        area.setSelectionRange(0, text.length);
        var done = false;
        try {
            done = document.execCommand('copy');
        } catch (ignored) {
            done = false;
        }
        body.removeChild(area);
        toast(done ? 'Copied' : 'Could not copy');
    }

    // ---------------------------------------------------------------- start

    /**
     * Pairing (§5): the token is in the fragment of /pair, which never reaches the server's log
     * or a Referer. It leaves the address bar before it is sent.
     */
    function pair() {
        var token = location.hash.replace(/^#/, '');
        history.replaceState(null, '', '/');
        if (!token) {
            showMessage('Scan the code shown by Smartphone Access in the IDE.', true);
            return;
        }
        showMessage('Waiting for the IDE…\nAllow this phone there.');
        fetch('/api/pair', {
            method: 'POST',
            credentials: 'same-origin',
            headers: {'Content-Type': 'application/json'},
            body: JSON.stringify({token: token})
        }).then(function (response) {
            if (response.ok) route();
            else showMessage('Pairing was not allowed.\nShow a new code in the IDE (Regenerate) and scan it again.', true);
        }).catch(function () {
            showMessage('The IDE cannot be reached.', true);
        });
    }

    document.addEventListener('DOMContentLoaded', function () {
        if (location.pathname === '/pair') pair();
        else route();
    });
})();
