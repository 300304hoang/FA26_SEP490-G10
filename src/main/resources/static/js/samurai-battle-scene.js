(function () {
    const canvas = document.getElementById('samuraiArenaCanvas');
    const container = document.getElementById('samuraiArena');
    if (!canvas || !container) return;

    const status = document.getElementById('samuraiSceneStatus');
    const reducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    const modelUrls = {
        'samurai-warrior': '/models/samurai/samurai-warrior.glb',
        ronin: '/models/samurai/ronin.glb'
    };
    const boneProfiles = {
        'samurai-warrior': {
            hips: 'Hips', spine: 'Spine', chest: 'Chest', neck: 'Neck', head: 'Head',
            shoulderL: 'UpperArm_L', elbowL: 'LowerArm_L', handL: 'Hand_L',
            shoulderR: 'UpperArm_R', elbowR: 'LowerArm_R', handR: 'Hand_R',
            thighL: 'UpperLeg_L', kneeL: 'LowerLeg_L', footL: 'Foot_L',
            thighR: 'UpperLeg_R', kneeR: 'LowerLeg_R', footR: 'Foot_R',
            weaponSocket: 'Hand_R', sheathSocket: 'Hips',
            weaponOffset: [0, .015, .015], weaponRotation: [0, 0, 0]
        },
        ronin: {
            hips: 'Hips', spine: 'Spine', chest: 'Chest', neck: 'Neck', head: 'Head',
            shoulderL: 'UpperArm_L', elbowL: 'LowerArm_L', handL: 'Hand_L',
            shoulderR: 'UpperArm_R', elbowR: 'LowerArm_R', handR: 'Hand_R',
            thighL: 'UpperLeg_L', kneeL: 'LowerLeg_L', footL: 'Foot_L',
            thighR: 'UpperLeg_R', kneeR: 'LowerLeg_R', footR: 'Foot_R',
            weaponSocket: 'Hand_R', sheathSocket: 'Hips',
            weaponOffset: [0, .01, .025], weaponRotation: [0, .04, 0]
        }
    };
    const attackMoves = ['QuickSlash', 'HeavySlash', 'ThrustAttack', 'ComboAttack'];
    const strikeProfiles = {
        quickslash: { duration: .86, impact: .4, forward: .14, hit: 'LightHit' },
        heavyslash: { duration: 1.28, impact: .68, forward: .23, hit: 'HeavyHit', heavy: true },
        thrustattack: { duration: .92, impact: .43, forward: .28, hit: 'HeavyHit', heavy: true },
        comboattack: { duration: 1.98, impact: 1.36, forward: .2, hit: 'HeavyHit', heavy: true },
        drawslash: { duration: 1.16, impact: .58, forward: .13, hit: 'LightHit' },
        counterattack: {
            duration: 1.12, clash: .34, impact: .58, forward: .18,
            hit: 'Stagger', heavy: true
        },
        specialattack: { duration: 1.5, impact: .58, forward: .26, hit: 'Knockback', heavy: true }
    };
    const actionAliases = {
        attack: 'QuickSlash', quickattack: 'QuickSlash', quickslash: 'QuickSlash',
        heavyattack: 'HeavySlash', heavyslash: 'HeavySlash',
        thrust: 'ThrustAttack', thrustattack: 'ThrustAttack',
        combo: 'ComboAttack', comboattack: 'ComboAttack',
        draw: 'DrawSlash', drawslash: 'DrawSlash', drawweapon: 'DrawWeapon',
        counter: 'CounterAttack', counterattack: 'CounterAttack',
        special: 'SpecialAttack', specialattack: 'SpecialAttack',
        defend: 'SwordBlock', block: 'SwordBlock', swordblock: 'SwordBlock',
        highguard: 'HighGuard', lowguard: 'LowGuard', parry: 'Parry',
        dodgeleft: 'DodgeLeft', dodgeright: 'DodgeRight', backstep: 'Backstep',
        hit: 'LightHit', lighthit: 'LightHit', heavyhit: 'HeavyHit',
        stagger: 'Stagger', knockback: 'Knockback', recover: 'Recover',
        victory: 'VictoryPose', victorypose: 'VictoryPose',
        defeat: 'DefeatPose', defeatpose: 'DefeatPose'
    };
    const state = {
        battleMode: 'PVP',
        playerCharacter: 'samurai-warrior',
        opponentCharacter: 'ronin',
        arena: 'castle',
        quality: 'medium',
        ready: false,
        loading: null,
        THREE: null,
        scene: null,
        camera: null,
        renderer: null,
        sunlight: null,
        clock: null,
        environment: null,
        actors: {},
        models: {},
        animationFrame: 0,
        resizeObserver: null,
        visibilityObserver: null,
        visible: true,
        disposed: false,
        spread: 1.62,
        stage: null,
        introStartedAt: 0,
        combatEvents: [],
        attackSequenceIndex: 0,
        impactEffect: null,
        cameraShake: null,
        cameraBasePosition: null,
        queuedEvents: [],
        eventIds: new Set(),
        flags: [],
        petals: null,
        sparks: null,
        slash: null
    };

    function setStatus(message) {
        if (status) status.textContent = message;
    }

    function queueEvent(event) {
        state.queuedEvents.push(event);
        if (state.queuedEvents.length > 12) state.queuedEvents.shift();
    }

    const api = {
        setBattleMode(mode) {
            const nextMode = mode === 'AI' ? 'AI' : 'PVP';
            if (state.battleMode === nextMode && (state.ready || state.loading)) return;
            state.battleMode = nextMode;
            container.dataset.battleMode = state.battleMode.toLowerCase();
            void initialize();
        },
        setCharacters(playerCharacter, opponentCharacter) {
            let changed = false;
            if (modelUrls[playerCharacter] && state.playerCharacter !== playerCharacter) {
                state.playerCharacter = playerCharacter;
                changed = true;
            }
            if (modelUrls[opponentCharacter] && state.opponentCharacter !== opponentCharacter) {
                state.opponentCharacter = opponentCharacter;
                changed = true;
            }
            if (changed && state.ready) {
                rebuildActors();
                beginIntro();
            }
        },
        setArena(arena) {
            if (!['temple', 'sakura', 'bamboo', 'castle', 'cyberpunk'].includes(arena)) return;
            if (state.arena === arena) return;
            state.arena = arena;
            if (state.ready) buildEnvironment();
        },
        setQuality(quality) {
            if (!['low', 'medium', 'high'].includes(quality)) return;
            if (state.quality === quality) return;
            state.quality = quality;
            applyQuality();
        },
        attack(side, move, eventId) {
            if (!rememberEventId(eventId)) return;
            const value = String(side || '').toUpperCase();
            const event = {
                type: 'attack',
                side: ['PLAYER', 'OPPONENT', 'BOTH'].includes(value) ? value : 'OPPONENT',
                move
            };
            if (state.ready) handleEvent(event);
            else queueEvent(event);
        },
        playAnimation(actor, animation, eventId) {
            if (!rememberEventId(eventId)) return;
            const event = { type: 'animation', actor, animation };
            if (state.ready) handleEvent(event);
            else queueEvent(event);
        },
        playCombatSequence(sequence, side, eventId) {
            if (!rememberEventId(eventId)) return;
            const event = { type: 'sequence', sequence, side };
            if (state.ready) handleEvent(event);
            else queueEvent(event);
        },
        setResult(outcome) {
            const event = { type: 'result', outcome };
            if (state.ready) handleEvent(event);
            else queueEvent(event);
        },
        getDiagnostics() {
            const actors = {};
            Object.entries(state.actors).forEach(([side, actor]) => {
                actor.model.updateMatrixWorld(true);
                const bonePose = {};
                ['hips', 'spine', 'chest', 'shoulderR', 'elbowR', 'handR',
                    'shoulderL', 'elbowL'].forEach(key => {
                    const bone = actor.model.getObjectByName(actor.profile[key]);
                    if (!bone) return;
                    const rest = bone.userData.jepsRestQuaternion || bone.quaternion;
                    const offset = rest.clone().invert().multiply(bone.quaternion);
                    const euler = new state.THREE.Euler().setFromQuaternion(offset, 'XYZ');
                    bonePose[key] = [euler.x, euler.y, euler.z].map(value =>
                        Number(value.toFixed(2)));
                });
                const handPosition = actor.model.getObjectByName(actor.profile.weaponSocket)
                    .getWorldPosition(new state.THREE.Vector3());
                const weaponPosition = actor.weapon.sword.getWorldPosition(new state.THREE.Vector3());
                const weaponTipPosition = actor.weapon.tip.getWorldPosition(new state.THREE.Vector3());
                actors[side] = {
                    model: actor.modelId,
                    skinnedMeshes: actor.skinnedMeshes,
                    bones: actor.animation.boneCount,
                    nativeClips: actor.animation.nativeNames,
                    customClips: actor.animation.customNames,
                    combatRigValid: actor.animation.combatRigValid,
                    currentAnimation: actor.animation.currentState,
                    weaponAttached: Boolean(actor.weapon && actor.weapon.attached),
                    weaponSocket: actor.weapon ? actor.weapon.socketName : null,
                    weaponMeshes: actor.weapon ? actor.weapon.meshCount : 0,
                    weaponVisible: Boolean(actor.weapon && actor.weapon.sword.visible),
                    weaponTrailVisible: Boolean(actor.weapon && actor.weapon.trail.visible),
                    handPosition: handPosition.toArray().map(value => Number(value.toFixed(2))),
                    weaponPosition: weaponPosition.toArray().map(value => Number(value.toFixed(2))),
                    weaponTipPosition: weaponTipPosition.toArray().map(value => Number(value.toFixed(2))),
                    rootPosition: actor.root.position.toArray().map(value => Number(value.toFixed(2))),
                    actionWeight: actor.animation.activeAction
                        ? Number(actor.animation.activeAction.getEffectiveWeight().toFixed(2)) : 0,
                    introActive: Boolean(actor.introStartedAt),
                    bonePose,
                    strikePhase: actor.animation.getStrikePhase()
                };
            });
            return {
                ready: state.ready,
                visible: state.visible,
                documentHidden: document.hidden,
                frameScheduled: Boolean(state.animationFrame),
                engine: state.THREE ? 'Three.js r' + state.THREE.REVISION : null,
                arena: state.arena,
                quality: state.quality,
                effects: {
                    slashVisible: Boolean(state.slash && state.slash.visible),
                    sparksOpacity: state.sparks ? state.sparks.points.material.opacity : 0,
                    activeStrikes: state.combatEvents.length,
                    cameraShake: Boolean(state.cameraShake)
                },
                actors
            };
        },
        dispose() {
            state.disposed = true;
            if (state.animationFrame) cancelAnimationFrame(state.animationFrame);
            if (state.resizeObserver) state.resizeObserver.disconnect();
            if (state.visibilityObserver) state.visibilityObserver.disconnect();
            Object.values(state.actors).forEach(actor => actor.weapon.dispose());
            if (state.renderer) state.renderer.dispose();
        }
    };
    window.JepsSamuraiScene = api;

    function rememberEventId(value) {
        const key = String(value || '');
        if (!key) return true;
        if (state.eventIds.has(key)) return false;
        state.eventIds.add(key);
        if (state.eventIds.size > 200) state.eventIds.delete(state.eventIds.values().next().value);
        return true;
    }

    function normalizeName(value) {
        return String(value || '').toLowerCase().replace(/[^a-z0-9]/g, '');
    }

    class CharacterAnimationController {
        constructor(THREE, root, clips, profile, weapon, modelId) {
            this.guard = solveGuard(root, profile, modelId);
            this.THREE = THREE;
            this.root = root;
            this.profile = profile;
            this.weapon = weapon;
            this.mixer = new THREE.AnimationMixer(root);
            this.nativeClips = new Map(clips.map(clip => [normalizeName(clip.name), clip]));
            this.nativeNames = clips.map(clip => clip.name);
            this.bones = new Map();
            root.traverse(object => {
                if (object.isBone) this.bones.set(object.name, object);
            });
            this.boneCount = this.bones.size;
            this.customClips = new Map();
            this.aliases = {
                attack: 'quickslash',
                defend: 'swordblock',
                hit: 'lighthit',
                victory: 'victorypose',
                defeat: 'defeatpose',
                quickattack: 'quickslash',
                heavyattack: 'heavyslash',
                thrust: 'thrustattack',
                combo: 'comboattack',
                drawslash: 'drawslash',
                special: 'specialattack',
                counter: 'counterattack',
                block: 'swordblock',
                dodge: 'dodgeleft',
                stagger: 'stagger',
                knockback: 'knockback',
                recover: 'recover'
            };
            this.activeAction = null;
            this.currentState = 'Idle';
            this.elapsed = 0;
            this.currentDuration = 0;
            this.createCombatClips();
            this.customNames = Array.from(this.customClips.values(), clip => clip.name
                .replace('JEPS_', '').replace(/([A-Z])/g, ' $1').trim());
            this.combatRigValid = Object.values(profile).filter(value => typeof value === 'string')
                .every(name => this.bones.has(name));
            if (!this.combatRigValid || this.customClips.size < 20) {
                throw new Error('Character rig cannot support the complete combat animation set.');
            }
            this.mixer.addEventListener('finished', event => {
                if (event.action !== this.activeAction) return;
                if (!['VictoryPose', 'DefeatPose'].includes(this.currentState)) this.play('Idle');
            });
        }

        makePoseClip(name, duration, poses) {
            const times = poses.map(pose => pose.time);
            const boneKeys = new Set();
            poses.forEach(pose => Object.keys(pose.bones).forEach(key => boneKeys.add(key)));
            Object.keys(this.guard.rotation).forEach(key => boneKeys.add(key));
            const tracks = [];
            boneKeys.forEach(key => {
                const bone = this.bones.get(this.profile[key]);
                if (!bone) throw new Error('Missing mapped bone for combat track: ' + key);
                const base = bone.userData.jepsRestQuaternion || bone.quaternion;
                const values = [];
                poses.forEach(pose => {
                    const offsets = pose.bones[key] || {};
                    const resting = !pose.bones[key] && this.guard.rotation[key];
                    const rotation = offsets.rotation || [0, 0, 0];
                    const offset = new this.THREE.Quaternion().setFromEuler(
                        new this.THREE.Euler(rotation[0], rotation[1], rotation[2], 'XYZ'));
                    if (resting) {
                        offset.copy(resting);
                        if (pose.breath && ['spine', 'chest', 'shoulderL', 'shoulderR'].includes(key)) {
                            offset.multiply(new this.THREE.Quaternion().setFromEuler(new this.THREE.Euler(pose.breath, 0, 0)));
                        }
                    }
                    const quaternion = base.clone().multiply(offset);
                    values.push(quaternion.x, quaternion.y, quaternion.z, quaternion.w);
                });
                tracks.push(new this.THREE.QuaternionKeyframeTrack(
                    bone.name + '.quaternion', times, values));
            });

            const hips = this.bones.get(this.profile.hips);
            if (hips) {
                const base = hips.userData.jepsRestPosition || hips.position;
                const values = [];
                poses.forEach(pose => {
                    const offset = (pose.bones.hips && pose.bones.hips.position) || [0, 0, 0];
                    const sink = this.guard.hips;
                    values.push(base.x + offset[0] + sink.x, base.y + offset[1] + sink.y - (pose.breath || 0) * .25, base.z + offset[2] + sink.z);
                });
                tracks.push(new this.THREE.VectorKeyframeTrack(
                    this.profile.hips + '.position', times, values));
            }
            const clip = new this.THREE.AnimationClip('JEPS_' + name, duration, tracks);
            this.customClips.set(normalizeName(name), clip);
        }

        createCombatClips() {
            const p = (time, bones) => ({ time, bones: bones || {} });
            this.makePoseClip('Idle', 3.4, [p(0), { time: 1.7, bones: {}, breath: .03 }, p(3.4)]);
            this.makePoseClip('QuickSlash', .86, [
                p(0), p(.18, {
                    hips: { rotation: [0, -.2, 0] }, spine: { rotation: [0, -.26, 0] },
                    chest: { rotation: [0, -.16, 0] }, shoulderR: { rotation: [-.42, -.24, -.82] },
                    elbowR: { rotation: [-.68, 0, 0] }, handR: { rotation: [0, 0, -.18] },
                    shoulderL: { rotation: [.1, 0, .22] }, elbowL: { rotation: [-.35, 0, 0] },
                    thighL: { rotation: [.14, 0, .04] }, thighR: { rotation: [-.1, 0, -.03] }
                }), p(.38, {
                    hips: { rotation: [0, .24, 0], position: [0, 0, .14] },
                    spine: { rotation: [0, .42, 0] }, chest: { rotation: [0, .24, 0] },
                    shoulderR: { rotation: [.5, .34, .82] }, elbowR: { rotation: [-.26, 0, .08] },
                    handR: { rotation: [0, .08, .28] }, shoulderL: { rotation: [-.18, 0, -.12] },
                    elbowL: { rotation: [-.5, 0, 0] }, thighL: { rotation: [.2, 0, .04] },
                    kneeL: { rotation: [-.18, 0, 0] }
                }), p(.58, {
                    hips: { rotation: [0, .12, 0], position: [0, 0, .08] },
                    spine: { rotation: [0, .18, 0] }, shoulderR: { rotation: [.18, .1, .32] },
                    elbowR: { rotation: [-.3, 0, 0] }
                }), p(.86)
            ]);
            this.makePoseClip('HeavySlash', 1.28, [
                p(0), p(.2, {
                    hips: { rotation: [0, -.32, 0], position: [0, -.05, -.03] },
                    spine: { rotation: [-.1, -.32, -.05] }, chest: { rotation: [-.12, -.18, 0] },
                    shoulderR: { rotation: [-1.05, -.22, -1.02] }, elbowR: { rotation: [-.9, 0, 0] },
                    handR: { rotation: [0, 0, -.2] }, shoulderL: { rotation: [-.38, 0, .56] },
                    elbowL: { rotation: [-.6, 0, 0] }, thighL: { rotation: [.24, 0, 0] },
                    thighR: { rotation: [.32, 0, 0] }, kneeL: { rotation: [-.36, 0, 0] },
                    kneeR: { rotation: [-.42, 0, 0] }
                }), p(.46, {
                    hips: { rotation: [0, -.24, 0], position: [0, .01, -.02] },
                    spine: { rotation: [-.2, -.34, -.08] }, chest: { rotation: [-.18, -.18, 0] },
                    shoulderR: { rotation: [-1.85, -.16, -.72] }, elbowR: { rotation: [-.78, 0, 0] },
                    shoulderL: { rotation: [-.48, 0, .45] }, elbowL: { rotation: [-.62, 0, 0] },
                    thighL: { rotation: [.25, 0, 0] }, thighR: { rotation: [.3, 0, 0] }
                }), p(.68, {
                    hips: { rotation: [0, .34, 0], position: [0, .04, .2] },
                    spine: { rotation: [.16, .44, 0] }, chest: { rotation: [.1, .25, 0] },
                    shoulderR: { rotation: [.95, .38, .68] }, elbowR: { rotation: [-.42, 0, .05] },
                    handR: { rotation: [0, .08, .3] }, shoulderL: { rotation: [.12, 0, -.14] },
                    elbowL: { rotation: [-.32, 0, 0] }, thighL: { rotation: [.05, 0, 0] },
                    thighR: { rotation: [.08, 0, 0] }, kneeL: { rotation: [-.08, 0, 0] },
                    kneeR: { rotation: [-.1, 0, 0] }
                }), p(.92, {
                    hips: { rotation: [0, .16, 0], position: [0, 0, .08] },
                    spine: { rotation: [0, .18, 0] }, shoulderR: { rotation: [.28, .1, .28] },
                    elbowR: { rotation: [-.32, 0, 0] }
                }), p(1.28)
            ]);
            this.makePoseClip('ThrustAttack', .92, [
                p(0), p(.22, {
                    hips: { rotation: [0, -.18, 0], position: [0, -.04, -.04] },
                    spine: { rotation: [0, -.22, 0] }, shoulderR: { rotation: [-.26, -.28, -.66] },
                    elbowR: { rotation: [-1.1, 0, 0] }, handR: { rotation: [0, 0, -.12] },
                    shoulderL: { rotation: [-.2, 0, .3] }, elbowL: { rotation: [-.38, 0, 0] },
                    thighL: { rotation: [.18, 0, 0] }, thighR: { rotation: [.23, 0, 0] },
                    kneeR: { rotation: [-.24, 0, 0] }
                }), p(.43, {
                    hips: { rotation: [0, .18, 0], position: [0, .02, .28] },
                    spine: { rotation: [0, .32, 0] }, chest: { rotation: [0, .16, 0] },
                    shoulderR: { rotation: [.24, .38, .4] }, elbowR: { rotation: [-.12, 0, 0] },
                    handR: { rotation: [0, .12, .08] }, shoulderL: { rotation: [.08, 0, -.08] },
                    thighL: { rotation: [.32, 0, 0] }, kneeL: { rotation: [-.3, 0, 0] },
                    thighR: { rotation: [.02, 0, 0] }, kneeR: { rotation: [-.05, 0, 0] }
                }), p(.57, {
                    hips: { rotation: [0, .18, 0], position: [0, .02, .24] },
                    shoulderR: { rotation: [.2, .38, .4] }, elbowR: { rotation: [-.12, 0, 0] }
                }), p(.92)
            ]);
            this.makePoseClip('ComboAttack', 1.98, [
                p(0), p(.17, {
                    hips: { rotation: [0, -.18, 0] }, spine: { rotation: [0, -.28, 0] },
                    shoulderR: { rotation: [-.4, -.2, -.78] }, elbowR: { rotation: [-.72, 0, 0] },
                    shoulderL: { rotation: [.08, 0, .18] }, elbowL: { rotation: [-.28, 0, 0] }
                }), p(.38, {
                    hips: { rotation: [0, .24, 0], position: [0, 0, .11] },
                    spine: { rotation: [0, .36, 0] }, shoulderR: { rotation: [.5, .25, .75] },
                    elbowR: { rotation: [-.22, 0, .08] }, shoulderL: { rotation: [-.12, 0, -.1] }
                }), p(.54, {
                    hips: { rotation: [0, .1, 0] }, shoulderR: { rotation: [.08, .12, .22] },
                    elbowR: { rotation: [-.3, 0, 0] }
                }), p(.72, {
                    hips: { rotation: [0, -.24, 0] }, spine: { rotation: [0, -.34, 0] },
                    shoulderR: { rotation: [-.28, -.28, -.75] }, elbowR: { rotation: [-.68, 0, 0] },
                    shoulderL: { rotation: [.22, 0, .25] }
                }), p(.96, {
                    hips: { rotation: [0, .28, 0], position: [0, 0, .12] },
                    spine: { rotation: [0, .42, 0] }, shoulderR: { rotation: [.52, .35, .76] },
                    elbowR: { rotation: [-.2, 0, .12] }, shoulderL: { rotation: [-.18, 0, -.16] }
                }), p(1.14, {
                    hips: { rotation: [0, -.28, 0], position: [0, -.04, -.03] },
                    spine: { rotation: [-.08, -.34, 0] }, shoulderR: { rotation: [-1.5, -.12, -.7] },
                    elbowR: { rotation: [-.72, 0, 0] }, shoulderL: { rotation: [-.3, 0, .3] },
                    thighL: { rotation: [.2, 0, 0] }, thighR: { rotation: [.2, 0, 0] }
                }), p(1.36, {
                    hips: { rotation: [0, .34, 0], position: [0, .02, .2] },
                    spine: { rotation: [.12, .42, 0] }, shoulderR: { rotation: [.92, .35, .65] },
                    elbowR: { rotation: [-.3, 0, .08] }, shoulderL: { rotation: [.08, 0, -.12] }
                }), p(1.62, {
                    hips: { rotation: [0, .12, 0], position: [0, 0, .05] },
                    spine: { rotation: [0, .14, 0] }, shoulderR: { rotation: [.2, .08, .24] },
                    elbowR: { rotation: [-.28, 0, 0] }
                }), p(1.98)
            ]);
            this.makePoseClip('DrawSlash', 1.16, [
                p(0, {
                    hips: { rotation: [0, -.14, 0] }, spine: { rotation: [0, -.16, 0] },
                    shoulderR: { rotation: [-.6, -.22, -.8] }, elbowR: { rotation: [-.9, 0, 0] },
                    handR: { rotation: [0, 0, -.2] }, shoulderL: { rotation: [.18, 0, .22] }
                }), p(.25, {
                    hips: { rotation: [0, -.18, 0] }, spine: { rotation: [0, -.2, 0] },
                    shoulderR: { rotation: [-.95, -.18, -.94] }, elbowR: { rotation: [-.85, 0, 0] },
                    handR: { rotation: [0, 0, -.2] }, shoulderL: { rotation: [.2, 0, .25] }
                }), p(.43, {
                    hips: { rotation: [0, .18, 0], position: [0, 0, .08] },
                    spine: { rotation: [0, .3, 0] }, shoulderR: { rotation: [.26, .32, .72] },
                    elbowR: { rotation: [-.26, 0, .08] }, handR: { rotation: [0, .1, .2] },
                    shoulderL: { rotation: [-.16, 0, -.1] }
                }), p(.68, {
                    hips: { rotation: [0, .12, 0] }, shoulderR: { rotation: [.12, .12, .28] },
                    elbowR: { rotation: [-.28, 0, 0] }
                }), p(1.16)
            ]);
            this.makePoseClip('DrawWeapon', .72, [
                p(0, {
                    hips: { rotation: [0, -.12, 0] }, spine: { rotation: [0, -.12, 0] },
                    shoulderR: { rotation: [-.58, -.16, -.72] }, elbowR: { rotation: [-.88, 0, 0] },
                    handR: { rotation: [0, 0, -.16] }, shoulderL: { rotation: [.12, 0, .18] }
                }), p(.2, {
                    hips: { rotation: [0, -.16, 0] }, spine: { rotation: [0, -.18, 0] },
                    shoulderR: { rotation: [-.88, -.12, -.86] }, elbowR: { rotation: [-.78, 0, 0] },
                    handR: { rotation: [0, 0, -.12] }, shoulderL: { rotation: [.16, 0, .2] }
                }), p(.42, {
                    hips: { rotation: [0, .16, 0], position: [0, 0, .05] },
                    spine: { rotation: [0, .22, 0] }, shoulderR: { rotation: [.2, .28, .62] },
                    elbowR: { rotation: [-.3, 0, .08] }, handR: { rotation: [0, .08, .18] },
                    shoulderL: { rotation: [-.08, 0, -.08] }
                }), p(.72)
            ]);
            this.makePoseClip('SwordBlock', .7, [
                p(0), p(.18, {
                    hips: { rotation: [0, -.08, 0] }, spine: { rotation: [0, -.12, 0] },
                    shoulderR: { rotation: [-.82, -.14, -.62] }, elbowR: { rotation: [-.72, 0, 0] },
                    shoulderL: { rotation: [-.66, .12, .58] }, elbowL: { rotation: [-.72, 0, 0] },
                    handL: { rotation: [0, 0, .12] }
                }), p(.36, {
                    hips: { rotation: [0, -.1, 0] }, spine: { rotation: [0, -.12, 0] },
                    shoulderR: { rotation: [-.86, -.12, -.62] }, elbowR: { rotation: [-.7, 0, 0] },
                    shoulderL: { rotation: [-.7, .12, .58] }, elbowL: { rotation: [-.7, 0, 0] }
                }), p(.7)
            ]);
            this.makePoseClip('HighGuard', .72, [
                p(0), p(.22, {
                    hips: { rotation: [0, -.08, 0] }, shoulderR: { rotation: [-1.85, 0, -.5] },
                    elbowR: { rotation: [-.5, 0, 0] }, shoulderL: { rotation: [-.42, 0, .45] },
                    elbowL: { rotation: [-.6, 0, 0] }, spine: { rotation: [-.08, 0, 0] }
                }), p(.45, {
                    shoulderR: { rotation: [-1.72, 0, -.42] }, elbowR: { rotation: [-.5, 0, 0] },
                    shoulderL: { rotation: [-.4, 0, .45] }, elbowL: { rotation: [-.6, 0, 0] }
                }), p(.72)
            ]);
            this.makePoseClip('LowGuard', .72, [
                p(0), p(.2, {
                    hips: { rotation: [0, 0, .12], position: [0, -.1, -.02] },
                    spine: { rotation: [.16, 0, 0] }, shoulderR: { rotation: [.22, -.12, -.66] },
                    elbowR: { rotation: [-.74, 0, 0] }, shoulderL: { rotation: [.35, 0, .48] },
                    elbowL: { rotation: [-.76, 0, 0] }, thighL: { rotation: [.28, 0, 0] },
                    thighR: { rotation: [.3, 0, 0] }, kneeL: { rotation: [-.42, 0, 0] },
                    kneeR: { rotation: [-.44, 0, 0] }
                }), p(.48, {
                    hips: { rotation: [0, 0, .1], position: [0, -.08, -.02] },
                    shoulderR: { rotation: [.2, -.1, -.62] }, elbowR: { rotation: [-.7, 0, 0] },
                    shoulderL: { rotation: [.32, 0, .46] }, elbowL: { rotation: [-.72, 0, 0] }
                }), p(.72)
            ]);
            this.makePoseClip('Parry', .78, [
                p(0), p(.16, {
                    hips: { rotation: [0, -.2, 0] }, spine: { rotation: [0, -.25, 0] },
                    shoulderR: { rotation: [-.92, -.22, -.72] }, elbowR: { rotation: [-.7, 0, 0] },
                    shoulderL: { rotation: [-.4, 0, .35] }
                }), p(.3, {
                    hips: { rotation: [0, .18, 0] }, spine: { rotation: [0, .24, 0] },
                    shoulderR: { rotation: [.16, .24, .66] }, elbowR: { rotation: [-.24, 0, .06] },
                    shoulderL: { rotation: [-.52, 0, .48] }, elbowL: { rotation: [-.45, 0, 0] }
                }), p(.48, {
                    hips: { rotation: [0, .28, 0], position: [0, 0, .08] },
                    spine: { rotation: [0, .32, 0] }, shoulderR: { rotation: [.55, .28, .76] },
                    elbowR: { rotation: [-.2, 0, .08] }, shoulderL: { rotation: [-.18, 0, -.12] }
                }), p(.78)
            ]);
            this.makePoseClip('DodgeLeft', .68, [
                p(0), p(.18, {
                    hips: { rotation: [0, .18, .16], position: [0, -.12, 0] },
                    spine: { rotation: [.12, .12, .18] }, shoulderR: { rotation: [-.3, 0, -.3] },
                    shoulderL: { rotation: [-.32, 0, .3] }, thighL: { rotation: [.35, 0, .12] },
                    thighR: { rotation: [.28, 0, -.1] }, kneeL: { rotation: [-.44, 0, 0] },
                    kneeR: { rotation: [-.35, 0, 0] }
                }), p(.42, {
                    hips: { rotation: [0, -.12, -.1], position: [0, -.04, 0] },
                    spine: { rotation: [0, -.1, -.12] }, shoulderR: { rotation: [-.18, 0, -.15] },
                    shoulderL: { rotation: [-.2, 0, .2] }
                }), p(.68)
            ]);
            this.makePoseClip('DodgeRight', .68, [
                p(0), p(.18, {
                    hips: { rotation: [0, -.18, -.16], position: [0, -.12, 0] },
                    spine: { rotation: [.12, -.12, -.18] }, shoulderR: { rotation: [-.32, 0, -.3] },
                    shoulderL: { rotation: [-.3, 0, .32] }, thighL: { rotation: [.28, 0, .1] },
                    thighR: { rotation: [.35, 0, -.12] }, kneeL: { rotation: [-.35, 0, 0] },
                    kneeR: { rotation: [-.44, 0, 0] }
                }), p(.42, {
                    hips: { rotation: [0, .12, .1], position: [0, -.04, 0] },
                    spine: { rotation: [0, .1, .12] }, shoulderR: { rotation: [-.18, 0, -.15] },
                    shoulderL: { rotation: [-.2, 0, .2] }
                }), p(.68)
            ]);
            this.makePoseClip('Backstep', .62, [
                p(0), p(.18, {
                    hips: { rotation: [0, -.12, 0], position: [0, -.08, -.04] },
                    spine: { rotation: [.1, -.12, 0] }, shoulderR: { rotation: [-.5, -.14, -.42] },
                    elbowR: { rotation: [-.58, 0, 0] }, shoulderL: { rotation: [-.28, 0, .3] },
                    thighL: { rotation: [.3, 0, 0] }, thighR: { rotation: [.18, 0, 0] },
                    kneeL: { rotation: [-.42, 0, 0] }
                }), p(.4, {
                    hips: { rotation: [0, 0, 0], position: [0, 0, -.02] },
                    spine: { rotation: [0, 0, 0] }, shoulderR: { rotation: [-.28, 0, -.3] }
                }), p(.62)
            ]);
            this.makePoseClip('LightHit', .52, [
                p(0), p(.12, {
                    hips: { rotation: [0, .08, -.16], position: [0, -.04, -.04] },
                    spine: { rotation: [.18, .14, -.16] }, chest: { rotation: [.12, .1, -.08] },
                    shoulderL: { rotation: [.3, 0, .32] }, shoulderR: { rotation: [.24, 0, -.3] },
                    handR: { rotation: [.08, 0, -.14] }
                }), p(.52)
            ]);
            this.makePoseClip('HeavyHit', .72, [
                p(0), p(.14, {
                    hips: { rotation: [.08, -.12, .2], position: [0, -.12, -.12] },
                    spine: { rotation: [.34, -.16, .28] }, chest: { rotation: [.2, -.12, .16] },
                    shoulderL: { rotation: [.58, 0, .42] }, shoulderR: { rotation: [.52, 0, -.42] },
                    elbowL: { rotation: [-.3, 0, -.15] }, elbowR: { rotation: [-.28, 0, .15] },
                    thighL: { rotation: [.28, 0, .06] }, thighR: { rotation: [.3, 0, -.06] }
                }), p(.72)
            ]);
            this.makePoseClip('Stagger', .96, [
                p(0), p(.18, {
                    hips: { rotation: [0, -.2, .18], position: [0, -.1, -.1] },
                    spine: { rotation: [.28, -.18, .22] }, shoulderL: { rotation: [.52, 0, .42] },
                    shoulderR: { rotation: [.42, 0, -.4] }, elbowL: { rotation: [-.42, 0, -.1] },
                    elbowR: { rotation: [-.35, 0, .12] }, thighL: { rotation: [.2, 0, 0] },
                    thighR: { rotation: [.28, 0, 0] }, kneeL: { rotation: [-.32, 0, 0] }
                }), p(.48, {
                    hips: { rotation: [0, .12, -.12], position: [0, -.05, -.04] },
                    spine: { rotation: [.14, .08, -.16] }, shoulderL: { rotation: [.24, 0, .24] },
                    shoulderR: { rotation: [.28, 0, -.24] }
                }), p(.96)
            ]);
            this.makePoseClip('Knockback', .78, [
                p(0), p(.15, {
                    hips: { rotation: [.14, -.12, .18], position: [0, -.14, -.17] },
                    spine: { rotation: [.42, -.18, .28] }, chest: { rotation: [.2, -.14, .12] },
                    shoulderL: { rotation: [.72, 0, .5] }, shoulderR: { rotation: [.68, 0, -.5] },
                    elbowL: { rotation: [-.36, 0, -.12] }, elbowR: { rotation: [-.36, 0, .12] },
                    thighL: { rotation: [.24, 0, 0] }, thighR: { rotation: [.32, 0, 0] },
                    kneeL: { rotation: [-.4, 0, 0] }, kneeR: { rotation: [-.4, 0, 0] }
                }), p(.78)
            ]);
            this.makePoseClip('Recover', .64, [
                p(0, {
                    hips: { rotation: [0, 0, .14], position: [0, -.08, 0] },
                    spine: { rotation: [.14, 0, .12] }, shoulderR: { rotation: [.25, 0, -.2] },
                    shoulderL: { rotation: [.25, 0, .2] }, thighL: { rotation: [.16, 0, 0] },
                    thighR: { rotation: [.16, 0, 0] }
                }), p(.28, {
                    hips: { rotation: [0, 0, .06], position: [0, -.03, 0] },
                    spine: { rotation: [.06, 0, .04] }, shoulderR: { rotation: [.12, 0, -.1] },
                    shoulderL: { rotation: [.12, 0, .1] }
                }), p(.64)
            ]);
            this.makePoseClip('CounterAttack', 1.12, [
                p(0), p(.18, {
                    hips: { rotation: [0, -.22, 0] }, spine: { rotation: [0, -.28, 0] },
                    shoulderR: { rotation: [-.82, -.18, -.78] }, elbowR: { rotation: [-.72, 0, 0] },
                    shoulderL: { rotation: [-.48, 0, .42] }, elbowL: { rotation: [-.6, 0, 0] }
                }), p(.34, {
                    hips: { rotation: [0, .12, 0] }, spine: { rotation: [0, .2, 0] },
                    shoulderR: { rotation: [.18, .25, .62] }, elbowR: { rotation: [-.24, 0, .06] },
                    shoulderL: { rotation: [-.62, 0, .55] }, elbowL: { rotation: [-.7, 0, 0] }
                }), p(.58, {
                    hips: { rotation: [0, .28, 0], position: [0, 0, .16] },
                    spine: { rotation: [0, .4, 0] }, shoulderR: { rotation: [.7, .32, .78] },
                    elbowR: { rotation: [-.2, 0, .08] }, shoulderL: { rotation: [-.14, 0, -.12] }
                }), p(.78, {
                    hips: { rotation: [0, .12, 0], position: [0, 0, .06] },
                    shoulderR: { rotation: [.2, .08, .24] }, elbowR: { rotation: [-.26, 0, 0] }
                }), p(1.12)
            ]);
            this.makePoseClip('SpecialAttack', 1.5, [
                p(0), p(.3, {
                    hips: { rotation: [0, -.28, 0], position: [0, -.06, -.06] },
                    spine: { rotation: [-.12, -.36, 0] }, chest: { rotation: [-.08, -.18, 0] },
                    shoulderR: { rotation: [-1.5, -.12, -.82] }, elbowR: { rotation: [-.72, 0, 0] },
                    shoulderL: { rotation: [-.58, 0, .62] }, elbowL: { rotation: [-.62, 0, 0] },
                    thighL: { rotation: [.2, 0, 0] }, thighR: { rotation: [.28, 0, 0] },
                    kneeL: { rotation: [-.3, 0, 0] }, kneeR: { rotation: [-.32, 0, 0] }
                }), p(.58, {
                    hips: { rotation: [0, .35, 0], position: [0, .04, .28] },
                    spine: { rotation: [.12, .48, 0] }, chest: { rotation: [.08, .25, 0] },
                    shoulderR: { rotation: [1.15, .4, .72] }, elbowR: { rotation: [-.28, 0, .08] },
                    shoulderL: { rotation: [.16, 0, -.12] }, thighL: { rotation: [.28, 0, 0] },
                    kneeL: { rotation: [-.22, 0, 0] }
                }), p(.82, {
                    hips: { rotation: [0, .18, 0], position: [0, 0, .12] },
                    spine: { rotation: [0, .2, 0] }, shoulderR: { rotation: [.22, .1, .24] },
                    elbowR: { rotation: [-.3, 0, 0] }
                }), p(1.5)
            ]);
            this.makePoseClip('VictoryPose', 1.3, [
                p(0), p(.38, {
                    hips: { rotation: [0, .08, 0] }, spine: { rotation: [-.08, .08, 0] },
                    shoulderR: { rotation: [-1.55, .04, -.4] }, elbowR: { rotation: [-.32, 0, 0] },
                    shoulderL: { rotation: [-.18, 0, .12] }, elbowL: { rotation: [-.28, 0, 0] }
                }), p(1.3, {
                    hips: { rotation: [0, .08, 0] }, spine: { rotation: [-.08, .08, 0] },
                    shoulderR: { rotation: [-1.55, .04, -.4] }, elbowR: { rotation: [-.32, 0, 0] },
                    shoulderL: { rotation: [-.18, 0, .12] }, elbowL: { rotation: [-.28, 0, 0] }
                })
            ]);
            this.makePoseClip('DefeatPose', 1.3, [
                p(0), p(.45, {
                    hips: { rotation: [0, 0, .2], position: [0, -.28, 0] },
                    spine: { rotation: [.56, 0, .18] }, shoulderL: { rotation: [.52, 0, .24] },
                    shoulderR: { rotation: [.5, 0, -.24] }, elbowL: { rotation: [-.24, 0, .14] },
                    elbowR: { rotation: [-.22, 0, -.12] }, thighL: { rotation: [.18, 0, 0] },
                    thighR: { rotation: [.18, 0, 0] }
                }), p(1.3, {
                    hips: { rotation: [0, 0, .2], position: [0, -.28, 0] },
                    spine: { rotation: [.56, 0, .18] }, shoulderL: { rotation: [.52, 0, .24] },
                    shoulderR: { rotation: [.5, 0, -.24] }, elbowL: { rotation: [-.24, 0, .14] },
                    elbowR: { rotation: [-.22, 0, -.12] }, thighL: { rotation: [.18, 0, 0] },
                    thighR: { rotation: [.18, 0, 0] }
                })
            ]);
        }

        findClip(name) {
            const requested = normalizeName(name);
            const key = this.aliases[requested] || requested;
            if (this.customClips.has(key)) return this.customClips.get(key);
            return this.nativeClips.get(key) || null;
        }

        play(name) {
            const requested = normalizeName(name);
            const key = this.aliases[requested] || requested;
            const clip = this.findClip(name);
            if (!clip) return false;
            const loop = ['idle', 'walk', 'run'].includes(key);
            const action = this.mixer.clipAction(clip);
            const fade = loop ? .16 : .1;
            if (this.activeAction && this.activeAction !== action) this.activeAction.fadeOut(fade);
            action.reset();
            action.enabled = true;
            action.setLoop(loop ? this.THREE.LoopRepeat : this.THREE.LoopOnce, loop ? Infinity : 1);
            action.clampWhenFinished = !loop;
            action.timeScale = loop ? 1 : 1.28;
            action.fadeIn(fade).play();
            this.activeAction = action;
            this.currentState = clip.name.replace('JEPS_', '');
            this.currentDuration = clip.duration;
            this.elapsed = 0;
            if (this.weapon) {
                if (key === 'drawslash' || key === 'drawweapon') this.weapon.setDrawn(false);
                else if (key !== 'idle' && key !== 'walk' && key !== 'run') this.weapon.setDrawn(true);
            }
            return true;
        }

        getProgress() {
            return this.currentDuration ? Math.min(1, this.elapsed / this.currentDuration) : 0;
        }

        getStrikePhase() {
            const windows = {
                quickslash: [.22, .68], heavyslash: [.43, .73], thrustattack: [.32, .68],
                comboattack: [.16, .76], drawslash: [.35, .7],
                counterattack: [.22, .72], specialattack: [.34, .7]
            };
            const key = normalizeName(this.currentState);
            const window = windows[key];
            const progress = this.getProgress();
            if (!window || progress < window[0] || progress > window[1]) return null;
            return (progress - window[0]) / (window[1] - window[0]);
        }

        update(delta) {
            const loop = ['Idle', 'Walk', 'Run'].includes(this.currentState);
            const timeScale = loop ? 1 : 1.28;
            this.elapsed += delta * timeScale;
            if (this.currentState === 'DrawWeapon' && this.elapsed >= .3 && this.weapon) {
                this.weapon.setDrawn(true);
            }
            if (this.currentState === 'DrawSlash' && this.elapsed >= .3 && this.weapon) {
                this.weapon.setDrawn(true);
            }
            this.mixer.update(delta * timeScale);
        }

        dispose() {
            this.mixer.stopAllAction();
        }
    }

    async function initialize() {
        if (state.ready || state.disposed) return;
        if (state.loading) return state.loading;
        state.loading = (async () => {
            const [THREE, loaderModule] = await Promise.all([
                import('three'),
                import('three/addons/loaders/GLTFLoader.js')
            ]);
            state.THREE = THREE;
            initializeRenderer(THREE);
            const loader = new loaderModule.GLTFLoader();
            const entries = await Promise.all(Object.entries(modelUrls).map(async ([id, url]) => {
                const gltf = await loader.loadAsync(url);
                let skinnedMeshes = 0;
                const bones = new Set();
                const profile = boneProfiles[id];
                gltf.scene.traverse(object => {
                    if (object.isSkinnedMesh) {
                        skinnedMeshes++;
                        object.castShadow = true;
                        object.receiveShadow = true;
                    }
                    if (object.isBone) {
                        bones.add(object.name);
                        object.userData.jepsRestQuaternion = object.quaternion.clone();
                        object.userData.jepsRestPosition = object.position.clone();
                    }
                });
                if (!skinnedMeshes || !gltf.animations.length) {
                    throw new Error('Model ' + id + ' is missing its rig or animation clips.');
                }
                const missingBones = Object.entries(profile)
                    .filter(([key, name]) => typeof name === 'string' && !bones.has(name))
                    .map(([key, name]) => key + ':' + name);
                const clipNames = new Set(gltf.animations.map(clip => normalizeName(clip.name)));
                const missingClips = ['idle', 'walk', 'run'].filter(name => !clipNames.has(name));
                if (missingBones.length || missingClips.length) {
                    throw new Error('Model ' + id + ' is missing combat bones or locomotion clips: '
                        + missingBones.concat(missingClips).join(', '));
                }
                return [id, {
                    scene: gltf.scene,
                    animations: gltf.animations,
                    skinnedMeshes,
                    profile
                }];
            }));
            state.models = Object.fromEntries(entries);
            state.ready = true;
            buildEnvironment();
            rebuildActors();
            beginIntro();
            state.queuedEvents.splice(0).forEach(event => handleEvent(event));
            container.classList.add('samurai-scene-ready');
            setStatus('');
            scheduleRender();
        })().catch(error => {
            console.error('Unable to load the Three.js Samurai Arena.', error);
            if (state.renderer) state.renderer.dispose();
            state.renderer = null;
            container.classList.add('samurai-scene-error');
            setStatus('Không tải được mô hình 3D. Câu hỏi và trận đấu vẫn hoạt động bình thường.');
        });
        return state.loading;
    }

    function initializeRenderer(THREE) {
        state.renderer = new THREE.WebGLRenderer({
            canvas,
            antialias: true,
            alpha: false,
            powerPreference: 'high-performance'
        });
        state.renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 1));
        state.renderer.outputColorSpace = THREE.SRGBColorSpace;
        state.renderer.shadowMap.enabled = true;
        state.renderer.shadowMap.type = THREE.PCFSoftShadowMap;
        state.scene = new THREE.Scene();
        state.camera = new THREE.PerspectiveCamera(30, 1, .1, 260);
        state.camera.position.set(0, 3.35, 5.9);
        
        state.cameraBasePosition = state.camera.position.clone();
        state.clock = new THREE.Clock();

        const hemisphere = new THREE.HemisphereLight(0xcfe0ee, 0x8a5a48, 1.7);
        state.scene.add(hemisphere);
        const sunlight = new THREE.DirectionalLight(0xffe2c4, 2.5);
        sunlight.position.set(-1.6, 6.5, 7);
        const rim = new THREE.DirectionalLight(0xff8a5c, 3.4);
        rim.position.set(0, 3.2, -9);
        state.scene.add(rim);
        state.renderer.toneMapping = THREE.ACESFilmicToneMapping;
        state.renderer.toneMappingExposure = 1.08;
        sunlight.castShadow = true;
        sunlight.shadow.camera.left = -8;
        sunlight.shadow.camera.right = 8;
        sunlight.shadow.camera.top = 8;
        sunlight.shadow.camera.bottom = -8;
        sunlight.shadow.bias = -.00025;
        state.sunlight = sunlight;
        state.scene.add(sunlight);
        state.slash = new THREE.Mesh(
            new THREE.TorusGeometry(.72, .038, 6, 36, Math.PI * .82),
            new THREE.MeshBasicMaterial({ color: 0xbaf5ff, transparent: true, opacity: .9, depthWrite: false })
        );
        state.slash.rotation.set(.15, 0, -.55);
        state.slash.visible = false;
        state.scene.add(state.slash);
        state.sparks = createSparks(THREE);
        state.scene.add(state.sparks.points);
        createStrikeEffects();

        state.resizeObserver = new ResizeObserver(resizeRenderer);
        state.resizeObserver.observe(container);
        state.visibilityObserver = new IntersectionObserver(entries => {
            state.visible = entries.some(entry => entry.isIntersecting);
            if (state.visible) scheduleRender();
            else if (state.animationFrame) {
                cancelAnimationFrame(state.animationFrame);
                state.animationFrame = 0;
            }
        });
        state.visibilityObserver.observe(container);
        document.addEventListener('visibilitychange', updateVisibility);
        canvas.addEventListener('webglcontextlost', handleContextLost);
        canvas.addEventListener('webglcontextrestored', handleContextRestored);
        resizeRenderer();
        applyQuality();
        container.classList.remove('samurai-webgl-fallback', 'samurai-scene-error');
    }

    function applyQuality() {
        if (!state.renderer || !state.THREE) return;
        const settings = {
            low: { pixelRatio: 1, shadows: false, shadowMapSize: 512 },
            medium: { pixelRatio: 1, shadows: false, shadowMapSize: 512 },
            high: { pixelRatio: 1.25, shadows: true, shadowMapSize: 1024 }
        }[state.quality];
        state.renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, settings.pixelRatio));
        state.renderer.shadowMap.enabled = settings.shadows;
        if (state.sunlight) {
            state.sunlight.castShadow = settings.shadows;
            state.sunlight.shadow.mapSize.set(settings.shadowMapSize, settings.shadowMapSize);
            state.sunlight.shadow.needsUpdate = true;
        }
        resizeRenderer();
    }

    function resizeRenderer() {
        if (!state.renderer || !state.camera) return;
        const rect = container.getBoundingClientRect();
        if (!rect.width || !rect.height) return;
        state.renderer.setSize(rect.width, rect.height, false);
        state.camera.aspect = rect.width / rect.height;
        layoutStage(rect.width, rect.height);
        scheduleRender();
    }

    function updateVisibility() {
        if (document.hidden) {
            if (state.animationFrame) cancelAnimationFrame(state.animationFrame);
            state.animationFrame = 0;
        } else {
            scheduleRender();
        }
    }

    function handleContextLost(event) {
        event.preventDefault();
        setStatus('Tạm dừng cảnh 3D do WebGL bị gián đoạn; trận đấu vẫn hoạt động.');
    }

    function handleContextRestored() {
        setStatus('WebGL đã khôi phục; đang tiếp tục dựng cảnh.');
        scheduleRender();
    }

    function createMaterial(THREE, color, options) {
        return new THREE.MeshStandardMaterial(Object.assign({ color, roughness: .82 }, options));
    }

    function makeMesh(geometry, material, x, y, z, group, rotation) {
        const mesh = new state.THREE.Mesh(geometry, material);
        mesh.position.set(x, y, z);
        if (rotation) mesh.rotation.set(rotation[0] || 0, rotation[1] || 0, rotation[2] || 0);
        mesh.castShadow = true;
        mesh.receiveShadow = true;
        group.add(mesh);
        return mesh;
    }

    function addBox(group, x, y, z, sx, sy, sz, color, options, rotation) {
        const geometry = new state.THREE.BoxGeometry(sx, sy, sz);
        return makeMesh(geometry, createMaterial(state.THREE, color, options), x, y, z, group, rotation);
    }

    function addCylinder(group, x, y, z, radiusTop, radiusBottom, height, color, segments) {
        const geometry = new state.THREE.CylinderGeometry(radiusTop, radiusBottom, height, segments || 10);
        return makeMesh(geometry, createMaterial(state.THREE, color), x, y, z, group);
    }

    function addSakuraTree(group, x, z, scale) {
        const trunk = addCylinder(group, x, scale * .85, z, .08 * scale, .15 * scale,
            1.7 * scale, 0x604335, 8);
        trunk.rotation.z = -.12;
        const branch = addCylinder(group, x + .32 * scale, 1.7 * scale, z, .045 * scale,
            .075 * scale, .9 * scale, 0x604335, 7);
        branch.rotation.z = -.76;
        const blossomMaterial = createMaterial(state.THREE, 0xf2a8bd, { roughness: .95 });
        const blossomGeometry = new state.THREE.IcosahedronGeometry(.42 * scale, 1);
        [
            [-.28, 2.2, 0], [.2, 2.55, .08], [.65, 2.15, -.08],
            [.72, 2.6, .1], [-.32, 2.72, -.05], [.18, 2.98, 0]
        ].forEach(([dx, y, dz]) => makeMesh(
            blossomGeometry, blossomMaterial, x + dx * scale, y * scale, z + dz * scale, group));
    }

    function addLantern(group, x, z) {
        addBox(group, x, .42, z, .48, .16, .42, 0x473634);
        addBox(group, x, .88, z, .3, .78, .3, 0x60403c);
        addBox(group, x, .9, z + .16, .18, .48, .025, 0xf6d99b,
            { emissive: 0x9d5425, emissiveIntensity: .65 });
        addBox(group, x, 1.34, z, .48, .13, .48, 0x493533);
        const cap = new state.THREE.ConeGeometry(.34, .24, 4);
        makeMesh(cap, createMaterial(state.THREE, 0x493533), x, 1.52, z, group, [0, Math.PI / 4, 0]);
    }

    function addFlag(group, x, y, z, color) {
        const geometry = new state.THREE.PlaneGeometry(.82, .5, 8, 5);
        const material = createMaterial(state.THREE, color, { side: state.THREE.DoubleSide, roughness: 1 });
        const flag = makeMesh(geometry, material, x, y, z, group);
        flag.userData.basePositions = geometry.attributes.position.array.slice();
        state.flags.push(flag);
        addCylinder(group, x - .43, y - .12, z, .025, .04, 1.5, 0x48372e, 6);
    }

    function buildTorii(group, x, z) {
        addCylinder(group, x - 1.9, 1.62, z, .13, .2, 3.25, 0x9e3932, 10);
        addCylinder(group, x + 1.9, 1.62, z, .13, .2, 3.25, 0x9e3932, 10);
        addBox(group, x, 3.2, z, 4.65, .25, .48, 0x7d302e);
        addBox(group, x, 3.43, z, 5.1, .16, .6, 0xb34739);
        addBox(group, x, 2.55, z, 3.6, .13, .3, 0x7d302e);
    }

    function buildFuji(group, x, z) {
        const mountain = new state.THREE.ConeGeometry(4.5, 5.7, 9);
        makeMesh(mountain, createMaterial(state.THREE, 0x82999d), x, 2.78, z, group,
            [0, Math.PI / 9, 0]);
        const snow = new state.THREE.ConeGeometry(1.65, 2.35, 9);
        makeMesh(snow, createMaterial(state.THREE, 0xe7eeeb), x, 4.42, z, group,
            [0, Math.PI / 9, 0]);
    }

    function buildTemple(group) {
        [-2.4, 2.4].forEach(x => [-3.6, -2.1].forEach(z => {
            addCylinder(group, x, 1.25, z, .12, .17, 2.5, 0x873d32, 10);
        }));
        addBox(group, 0, 2.5, -3.55, 5.2, .28, .36, 0x74352d);
        addBox(group, 0, 2.72, -3.55, 5.8, .14, .58, 0xb14b38);
        addBox(group, 0, 2.53, -2.1, 5.2, .25, .35, 0x74352d);
        addBox(group, 0, 2.72, -2.1, 5.8, .14, .58, 0xb14b38);
        addBox(group, 0, 3.05, -4.7, 4.4, .25, 2.5, 0x473934, null, [-.1, 0, 0]);
        addBox(group, 0, 3.42, -4.4, 4.9, .12, 2.75, 0x352f31, null, [-.08, 0, 0]);
        addBox(group, 0, 1.02, -4.2, 3.2, .22, 1.4, 0x9c8170);
        addLantern(group, -3.25, -.4);
        addLantern(group, 3.25, -.4);
        buildTorii(group, 0, -7.3);
        buildFuji(group, -5.3, -13.6);
        addFlag(group, -2.95, 2.1, -3.5, 0xa53d37);
        addFlag(group, 2.95, 2.1, -3.5, 0x36557b);
    }

    function buildSakuraGarden(group) {
        addBox(group, 0, .1, -4.8, 9.5, .2, 1.4, 0x93806a);
        addLantern(group, -3.4, -1.6);
        addLantern(group, 3.4, -1.8);
        addSakuraTree(group, -4.2, -3.8, 1.05);
        addSakuraTree(group, 4.25, -4.1, 1.05);
        addSakuraTree(group, -6.3, -6.5, .72);
        addSakuraTree(group, 6.2, -6.2, .74);
        buildTorii(group, 0, -8.1);
        buildFuji(group, -5.5, -14);
    }

    function buildBambooForest(group) {
        for (let index = 0; index < 36; index++) {
            const side = index % 2 === 0 ? -1 : 1;
            const row = Math.floor(index / 2);
            const x = side * (3.4 + (row % 4) * .75);
            const z = -1.2 - Math.floor(row / 4) * 1.15;
            const height = 4.2 + (row % 5) * .42;
            addCylinder(group, x, height / 2, z, .065, .085, height, 0x557852, 7);
            [1.1, 2.1, 3.1].forEach(y => {
                addBox(group, x, Math.min(height - .15, y), z, .14, .045, .12, 0xa2a66b);
            });
            const leaf = new state.THREE.ConeGeometry(.32, .9, 5);
            [-1, 1].forEach(direction => makeMesh(
                leaf, createMaterial(state.THREE, 0x47724d), x + direction * .22,
                Math.min(height - .2, 3.6), z, group, [0, 0, direction * .8]));
        }
        addFlag(group, -2.7, 2, -4.6, 0xe7d9bb);
    }

    function buildCastle(group) {
        addBox(group, 0, .55, -4.3, 7.2, .8, 2.2, 0xddd8c9);
        addBox(group, 0, 1.3, -4.45, 5.6, .8, 1.8, 0xe8e4d7);
        addBox(group, 0, 2.1, -4.55, 4, .8, 1.4, 0xf0eadb);
        addBox(group, 0, 2.55, -4.55, 4.5, .18, 1.8, 0x353d49);
        addBox(group, 0, 3.05, -4.55, 3.5, .15, 1.4, 0x414653);
        addBox(group, 0, 3.48, -4.55, 2.45, .13, 1.1, 0x343b47);
        [-2.5, 2.5].forEach(x => {
            addBox(group, x, 1.3, -3.8, .48, 1.9, .48, 0x733e35);
            addBox(group, x, 2.3, -3.8, .8, .12, .75, 0x373d48);
            addFlag(group, x, 2.55, -3.8, x < 0 ? 0x9e3f36 : 0x405986);
        });
        addSakuraTree(group, -4.8, -3.8, .72);
        addSakuraTree(group, 4.9, -4, .72);
    }

    function buildCyberpunk(group) {
        const THREE = state.THREE;
        const buildings = [
            [-5, 2.6, -6, 1.5, 5.2, 1.5, 0x252044],
            [-3.3, 1.9, -6.8, 1.2, 3.8, 1.2, 0x272b52],
            [4.6, 2.8, -6.4, 1.7, 5.6, 1.5, 0x2a2049],
            [2.8, 1.7, -7, 1.15, 3.4, 1.1, 0x22334b],
            [0, 2.2, -8.3, 1.35, 4.4, 1.3, 0x252743]
        ];
        buildings.forEach(([x, y, z, sx, sy, sz, color]) => {
            addBox(group, x, y, z, sx, sy, sz, color);
            const strips = Math.max(2, Math.floor(sy));
            for (let index = 0; index < strips; index++) {
                const neon = index % 2 ? 0x32d9ff : 0xff52c8;
                addBox(group, x, .5 + index * .72, z + sz / 2 + .015,
                    sx * .64, .055, .025, neon, { emissive: neon, emissiveIntensity: 1.4 });
            }
        });
        addBox(group, 0, 2.3, -3.8, 4.2, .16, .26, 0x2de4ff,
            { emissive: 0x14a9ff, emissiveIntensity: 1.8 });
        addBox(group, 0, 2.52, -3.8, 3.2, .12, .22, 0xf34fb9,
            { emissive: 0xb81c86, emissiveIntensity: 1.6 });
        const pink = new THREE.PointLight(0xff39c7, 5, 12);
        pink.position.set(-3, 4, -2);
        const blue = new THREE.PointLight(0x24bfff, 4, 12);
        blue.position.set(3.2, 3.6, -3);
        group.add(pink, blue);
    }

    function createPetals(group) {
        const THREE = state.THREE;
        const count = reducedMotion ? 0 : 72;
        if (!count) return;
        const positions = new Float32Array(count * 3);
        const velocities = [];
        for (let index = 0; index < count; index++) {
            positions[index * 3] = (Math.random() - .5) * 14;
            positions[index * 3 + 1] = Math.random() * 5 + .5;
            positions[index * 3 + 2] = (Math.random() - .5) * 12 - 2;
            velocities.push([Math.random() * .28 - .14, .25 + Math.random() * .35,
                Math.random() * .16 - .08, Math.random() * Math.PI * 2]);
        }
        const geometry = new THREE.BufferGeometry();
        const attribute = new THREE.BufferAttribute(positions, 3);
        attribute.setUsage(THREE.DynamicDrawUsage);
        geometry.setAttribute('position', attribute);
        const material = new THREE.PointsMaterial({
            color: state.arena === 'cyberpunk' ? 0x76eaff : 0xf4afc1,
            size: .075,
            transparent: true,
            opacity: .9,
            depthWrite: false,
            sizeAttenuation: true
        });
        state.petals = { points: new THREE.Points(geometry, material), velocities };
        group.add(state.petals.points);
    }

    function disposeGroup(group) {
        if (!group) return;
        group.traverse(object => {
            if (object.geometry) object.geometry.dispose();
            if (object.material) {
                const materials = Array.isArray(object.material) ? object.material : [object.material];
                materials.forEach(material => material.dispose());
            }
        });
        state.scene.remove(group);
    }

    function buildEnvironment() {
        if (!state.scene || !state.THREE) return;
        disposeGroup(state.environment);
        if (state.arena === 'castle') { buildDuskCastle(); return; }
        state.flags = [];
        state.petals = null;
        const THREE = state.THREE;
        const group = new THREE.Group();
        state.environment = group;
        state.scene.add(group);
        const preset = state.arena;
        const palettes = {
            temple: [0x9cc8d0, 0x71866b, 0x4c7554, .012],
            sakura: [0xc6d8df, 0x8e9b7a, 0x617b5a, .009],
            bamboo: [0x91b3a0, 0x6a7950, 0x3e603e, .02],
            castle: [0xa7c1d2, 0x6e8068, 0x526d49, .014],
            cyberpunk: [0x151b3b, 0x241d41, 0x191b32, .035]
        };
        const [sky, fogColor, ground, fogDensity] = palettes[preset];
        state.scene.background = new THREE.Color(sky);
        state.scene.fog = new THREE.FogExp2(fogColor, fogDensity);
        const floor = makeMesh(new THREE.PlaneGeometry(32, 28),
            createMaterial(THREE, ground, { roughness: 1 }), 0, -.08, -2, group);
        floor.rotation.x = -Math.PI / 2;
        floor.castShadow = false;
        floor.receiveShadow = true;
        const arena = makeMesh(new THREE.CylinderGeometry(3.2, 3.35, .15, 48),
            createMaterial(THREE, preset === 'cyberpunk' ? 0x31304c : 0x9c896b),
            0, .015, .35, group);
        arena.receiveShadow = true;
        addBox(group, 0, -.02, .35, 5.7, .07, 4.3,
            preset === 'cyberpunk' ? 0x424365 : 0xc3ac7f);
        if (preset === 'temple') buildTemple(group);
        if (preset === 'sakura') buildSakuraGarden(group);
        if (preset === 'bamboo') buildBambooForest(group);
        if (preset === 'castle') buildCastle(group);
        if (preset === 'cyberpunk') buildCyberpunk(group);
        if (preset !== 'sakura' && preset !== 'castle' && preset !== 'cyberpunk') {
            addSakuraTree(group, -5.3, -3.8, .8);
            addSakuraTree(group, 5.4, -4.1, .78);
        }
        createPetals(group);
        if (state.slash) state.scene.add(state.slash);
        if (state.sparks) state.scene.add(state.sparks.points);
        state.flags.forEach(flag => {
            flag.userData.basePositions = flag.geometry.attributes.position.array.slice();
        });
    }

    /* ===== Dàn cảnh "hoàng hôn trước thành" (thay buildCastle + camera cũ) ===== */

    // Camera đặt thấp, nhìn ngang. Mọi vật ở hậu cảnh neo theo khung hình để
    // màn rộng lẫn điện thoại đều thấy đủ hai đấu sĩ và mặt trời.
    function layoutStage(width, height) {
        const camera = state.camera;
        const aspect = width / height;
        const tan = Math.tan(camera.fov * Math.PI / 360);
        const wide = Math.min(1, Math.max(0, (aspect - .5) / 1));
        state.spread = .88 + .74 * wide;
        const need = 2 * (state.spread + .62 + .2 * wide);
        const distance = Math.max(6.85, need / (2 * tan * aspect));
        const visible = 2 * distance * tan;
        const eye = .95;
        const feet = .585 + .05 * wide;
        const horizon = feet - eye / visible;
        camera.position.set(0, eye, .55 + distance);
        camera.rotation.set(0, 0, 0);
        camera.setViewOffset(width, height, 0, (.5 - horizon) * height, width, height);
        state.cameraBasePosition.copy(camera.position);
        Object.values(state.actors).forEach(actor => {
            actor.baseX = actor.side === 'player' ? -state.spread : state.spread;
        });

        const sunY = horizon - .105 + .01 * (1 - wide);
        const sunR = Math.min(.138, .27 * aspect);
        container.style.setProperty('--sun-y', (sunY * 100).toFixed(2) + '%');
        container.style.setProperty('--sun-r', (sunR * height).toFixed(1) + 'px');
        const stage = state.stage;
        if (!stage) return;
        const at = depth => ({
            z: camera.position.z - depth,
            half: depth * tan * aspect,
            full: 2 * depth * tan
        });
        const sky = at(150);
        stage.sky.position.set(0, eye + (horizon - .5) * sky.full, sky.z);
        stage.sky.scale.set(sky.half * 2.1, sky.full * 1.02, 1);
        stage.sky.material.uniforms.horizon.value = 1 - horizon;
        const sun = at(140);
        stage.sun.position.set(0, eye + (horizon - sunY) * sun.full, sun.z);
        stage.sun.scale.setScalar(sunR * sun.full);
        stage.glow.position.set(0, stage.sun.position.y, sun.z - 1);
        stage.glow.scale.setScalar(sunR * sun.full * 6.4);
        const gateFull = Math.min(17, eye / Math.max(.05, 1.48 * sunR - (horizon - sunY)));
        const gate = at(gateFull / (2 * tan));
        stage.torii.position.set(0, 0, gate.z);
        stage.torii.scale.setScalar(sunR * gate.full / 1.35);
        const keep = at(37);
        const size = Math.min(1.1, Math.max(.5, keep.half / 18));
        stage.castle.position.set(keep.half * .7, 0, keep.z);
        stage.castle.scale.setScalar(size);
        const near = at(distance + 2.9);
        stage.treeL.position.set(-near.half * .9, 0, near.z);
        stage.treeL.scale.setScalar(.72 + .4 * wide);
        const far = at(distance + 6);
        stage.treeR.position.set(far.half * 1.12, 0, far.z);
        stage.treeR.scale.setScalar(.7 + .3 * wide);
        const fuji = at(125);
        stage.fuji.position.set(-fuji.half * .56, eye - 1, fuji.z);
        stage.fuji.scale.setScalar(Math.min(1, .45 + fuji.half / 110));
        [[stage.flagL, -1], [stage.flagR, 1]].forEach(([flag, sign]) => {
            flag.position.set(sign * (state.spread + .5 + .95 * wide), 0, -3.4);
        });
    }

    function flat(color, options) {
        return new state.THREE.MeshBasicMaterial(Object.assign({ color, fog: false, toneMapped: false }, options));
    }

    function canvasTexture(size, draw) {
        const surface = document.createElement('canvas');
        surface.width = surface.height = size;
        draw(surface.getContext('2d'), size);
        const texture = new state.THREE.CanvasTexture(surface);
        texture.colorSpace = state.THREE.SRGBColorSpace;
        texture.anisotropy = 8;
        return texture;
    }

    function seeded(seed) {
        return () => {
            seed = (seed * 16807) % 2147483647;
            return (seed - 1) / 2147483646;
        };
    }

    // Mái ngói Nhật: sườn lõm, bốn góc hất lên.
    function curvedRoof(w, d, topW, topD, h, lift) {
        const THREE = state.THREE;
        const rings = 6, side = 10, points = [], index = [];
        for (let r = 0; r <= rings; r++) {
            const t = r / rings;
            const hw = (w + (topW - w) * t) / 2, hd = (d + (topD - d) * t) / 2;
            const y = h * Math.pow(t, 1.55);
            const corners = [[-hw, hd], [hw, hd], [hw, -hd], [-hw, -hd]];
            for (let c = 0; c < 4; c++) {
                const a = corners[c], b = corners[(c + 1) % 4];
                for (let i = 0; i < side; i++) {
                    const u = i / side;
                    const curl = lift * Math.pow(Math.abs(u * 2 - 1), 4) * Math.pow(1 - t, 2);
                    points.push(a[0] + (b[0] - a[0]) * u, y + curl, a[1] + (b[1] - a[1]) * u);
                }
            }
        }
        const ring = side * 4;
        for (let r = 0; r < rings; r++) for (let i = 0; i < ring; i++) {
            const a = r * ring + i, b = r * ring + (i + 1) % ring;
            index.push(a, b, a + ring, b, b + ring, a + ring);
        }
        const geometry = new THREE.BufferGeometry();
        geometry.setAttribute('position', new THREE.Float32BufferAttribute(points, 3));
        geometry.setIndex(index);
        geometry.computeVertexNormals();
        return geometry;
    }

    function buildTenshu() {
        const THREE = state.THREE;
        const keep = new THREE.Group();
        const tile = createMaterial(THREE, 0x3d5262, { roughness: .7, side: THREE.DoubleSide });
        const plaster = 0xf3e3d3, timber = 0x4a3230;
        const stone = new THREE.CylinderGeometry(3.5, 4.5, 1.7, 4, 5);
        stone.rotateY(Math.PI / 4);
        const base = makeMesh(stone, createMaterial(THREE, 0x8b7d78, { flatShading: true }), 0, .85, 0, keep);
        base.scale.z = .82;
        const tiers = [[4.7, 3.7, 1.15], [3.7, 2.9, 1], [2.8, 2.15, .9], [1.95, 1.5, .8]];
        let y = 1.7;
        tiers.forEach(([w, d, h], level) => {
            const last = level === tiers.length - 1;
            addBox(keep, 0, y + h / 2, 0, w, h, d, plaster);
            addBox(keep, 0, y + .16, 0, w + .04, .3, d + .04, timber);
            const count = 5 - level;
            for (let i = 0; i < count; i++) {
                const x = (i - (count - 1) / 2) * (w / (count + .3));
                const lit = (i + level) % 2 === 0;
                addBox(keep, x, y + h * .58, d / 2 + .02, .26, .32, .04, lit ? 0xffc873 : 0x3a2a2c,
                    lit ? { emissive: 0xff9d3c, emissiveIntensity: 1.5 } : null);
            }
            y += h;
            const next = tiers[level + 1] || [.9, .12];
            const roofH = last ? .95 : .5;
            makeMesh(curvedRoof(w + 1.15, d + 1.15, last ? 1.15 : next[0], last ? .1 : next[1], roofH, .24),
                tile, 0, y - .06, 0, keep);
            if (level === 0 || level === 2) {
                const gable = new THREE.Shape();
                const gw = level ? .75 : 1.1, gh = level ? .55 : .75;
                gable.moveTo(-gw, 0);
                gable.quadraticCurveTo(-gw * .35, gh * .3, 0, gh);
                gable.quadraticCurveTo(gw * .35, gh * .3, gw, 0);
                gable.closePath();
                const body = new THREE.ExtrudeGeometry(gable, { depth: .7, bevelEnabled: false });
                makeMesh(body, tile, 0, y + .02, d / 2 - .2, keep);
                const face = makeMesh(new THREE.ShapeGeometry(gable), createMaterial(THREE, plaster),
                    0, y + .05, d / 2 + .52, keep);
                face.scale.setScalar(.78);
            }
            y += last ? roofH : roofH * .72;
        });
        [-1, 1].forEach(sign => {
            const fish = makeMesh(new THREE.ConeGeometry(.09, .42, 6),
                createMaterial(THREE, 0xe6b04a, { metalness: .6, roughness: .35, emissive: 0x6b3d08 }),
                sign * .52, y + .1, 0, keep);
            fish.rotation.z = -sign * .35;
        });
        // Tường thành thấp chạy ngang
        [[-5.2, 4.4], [6.2, 5.4]].forEach(([x, w]) => {
            addBox(keep, x, .45, 1.6, w, .9, .5, 0x8b7d78);
            addBox(keep, x, 1.25, 1.6, w, .75, .3, plaster);
            makeMesh(curvedRoof(w + .3, .95, w + .1, .06, .32, .05), tile, x, 1.6, 1.6, keep);
        });
        return keep;
    }

    function buildGate() {
        const THREE = state.THREE;
        const gate = new THREE.Group();
        const red = 0xb5382b, dark = 0x2c2328;
        [-1, 1].forEach(sign => {
            const post = addCylinder(gate, sign * 1.85, 1.95, 0, .14, .18, 3.9, red, 18);
            post.rotation.z = sign * .035;
            addCylinder(gate, sign * 1.92, .16, 0, .23, .25, .34, dark, 18);
        });
        addBox(gate, 0, 3.5, 0, 4.5, .19, .2, red);
        const beam = (w, h, d, y, bow, color) => {
            const geometry = new THREE.BoxGeometry(w, h, d, 24, 1, 1);
            const p = geometry.attributes.position;
            for (let i = 0; i < p.count; i++) {
                p.setY(i, p.getY(i) + bow * Math.pow(p.getX(i) / (w / 2), 2));
            }
            geometry.computeVertexNormals();
            makeMesh(geometry, createMaterial(THREE, color), 0, y, 0, gate);
        };
        beam(5, .2, .3, 3.97, .16, red);
        beam(5.4, .13, .42, 4.13, .2, dark);
        addBox(gate, 0, 3.74, .02, .36, .34, .12, dark);
        return gate;
    }

    function buildBlossomTree(seed, lean) {
        const THREE = state.THREE;
        const random = seeded(seed);
        const tree = new THREE.Group();
        const bark = createMaterial(THREE, 0x4a3534, { roughness: 1 });
        const limb = (points, radius) => {
            const curve = new THREE.CatmullRomCurve3(points.map(p => new THREE.Vector3(...p)));
            const geometry = new THREE.TubeGeometry(curve, 14, radius, 7);
            const p = geometry.attributes.position, centre = new THREE.Vector3();
            for (let i = 0; i < p.count; i++) {
                const t = Math.floor(i / 8) / 14;
                curve.getPointAt(Math.min(1, t), centre);
                const k = 1 - t * .72;
                p.setXYZ(i, centre.x + (p.getX(i) - centre.x) * k, centre.y + (p.getY(i) - centre.y) * k,
                    centre.z + (p.getZ(i) - centre.z) * k);
            }
            geometry.computeVertexNormals();
            makeMesh(geometry, bark, 0, 0, 0, tree);
        };
        const s = lean;
        limb([[0, -.1, 0], [-.1 * s, .7, 0], [.12 * s, 1.35, .05], [.02 * s, 2.3, 0]], .2);
        limb([[.08 * s, 1.2, 0], [.55 * s, 1.75, .1], [1.25 * s, 2.1, .15]], .1);
        limb([[0, 1.45, 0], [-.55 * s, 1.95, -.1], [-1.1 * s, 2.5, -.1]], .09);
        const centres = [[1.25 * s, 2.2, .15, .62], [.65 * s, 2.35, .1, .68], [0, 2.65, 0, .8],
            [-.6 * s, 2.5, -.1, .72], [-1.15 * s, 2.6, -.1, .58], [.35 * s, 3.05, 0, .62], [-.45 * s, 3.1, 0, .55]];
        const count = 850;
        const petals = new THREE.InstancedMesh(new THREE.IcosahedronGeometry(1, 0),
            new THREE.MeshStandardMaterial({ roughness: 1, flatShading: true, emissive: 0x6b2b38, emissiveIntensity: .35 }), count);
        const dummy = new THREE.Object3D(), color = new THREE.Color();
        const low = new THREE.Color(0xc9647f), high = new THREE.Color(0xffd9dc);
        for (let i = 0; i < count; i++) {
            const [cx, cy, cz, r] = centres[i % centres.length];
            const a = random() * Math.PI * 2, b = Math.acos(random() * 2 - 1), q = r * Math.cbrt(.35 + random() * .65);
            const oy = Math.cos(b) * q * .72;
            dummy.position.set(cx + Math.sin(b) * Math.cos(a) * q, cy + oy, cz + Math.sin(b) * Math.sin(a) * q * .8);
            dummy.rotation.set(random() * 3, random() * 3, random() * 3);
            dummy.scale.setScalar(.045 + random() * .075);
            dummy.updateMatrix();
            petals.setMatrixAt(i, dummy.matrix);
            petals.setColorAt(i, color.copy(low).lerp(high,
                Math.min(1, Math.max(0, .5 + oy / r * .6 + random() * .3 - .1))));
        }
        petals.castShadow = false;
        tree.add(petals);
        return tree;
    }

    // Cờ nobori đánh dấu phe: đỏ son bên bạn, chàm bên đối thủ.
    function buildNobori(color, crest) {
        const THREE = state.THREE;
        const flag = new THREE.Group();
        addCylinder(flag, 0, 1.45, 0, .022, .03, 2.9, 0x33272a, 8);
        const arm = addCylinder(flag, .26, 2.78, 0, .014, .014, .56, 0x33272a, 6);
        arm.rotation.z = Math.PI / 2;
        const texture = canvasTexture(512, (g, size) => {
            g.fillStyle = color; g.fillRect(0, 0, size, size);
            g.fillStyle = '#fff4e6';
            g.fillRect(0, 0, size, 14); g.fillRect(0, size - 60, size, 14);
            g.save(); g.scale(4, 1); // vải hẹp nên bù tỉ lệ ngang
            g.translate(64, 130);
            g.beginPath(); g.arc(0, 0, 44, 0, 7); g.lineWidth = 6; g.strokeStyle = '#fff4e6'; g.stroke();
            for (let i = 0; i < 3; i++) {
                g.save(); g.rotate(i * Math.PI * 2 / 3);
                g.beginPath();
                if (crest === 'player') g.arc(0, -19, 14, 0, 7);
                else { g.moveTo(0, -34); g.lineTo(15, -8); g.lineTo(-15, -8); }
                g.fill(); g.restore();
            }
            g.restore();
        });
        const geometry = new THREE.PlaneGeometry(.5, 2, 6, 14);
        const cloth = makeMesh(geometry, createMaterial(THREE, 0xffffff,
            { map: texture, side: THREE.DoubleSide, roughness: 1 }), .28, 1.76, 0, flag);
        cloth.userData.basePositions = geometry.attributes.position.array.slice();
        state.flags.push(cloth);
        return flag;
    }

    function buildStoneLantern(group, x, z) {
        const stone = createMaterial(state.THREE, 0x8d8580, { flatShading: true });
        const C = state.THREE.CylinderGeometry;
        makeMesh(new C(.26, .3, .14, 6), stone, x, .07, z, group);
        makeMesh(new C(.1, .13, .62, 8), stone, x, .44, z, group);
        makeMesh(new C(.25, .15, .13, 6), stone, x, .8, z, group);
        makeMesh(new C(.15, .15, .26, 6), createMaterial(state.THREE, 0xffd28a,
            { emissive: 0xff9a3d, emissiveIntensity: 1.7 }), x, .99, z, group);
        makeMesh(new C(.05, .36, .2, 6), stone, x, 1.22, z, group);
        makeMesh(new state.THREE.SphereGeometry(.06, 8, 6), stone, x, 1.35, z, group);
        const light = new state.THREE.PointLight(0xffa04d, 2.4, 3.2);
        light.position.set(x, 1, z + .35);
        group.add(light);
    }

    function buildDuskCastle() {
        const THREE = state.THREE;
        const group = new THREE.Group();
        const random = seeded(77);
        state.environment = group;
        state.scene.add(group);
        state.scene.background = new THREE.Color(0xf2b491);
        state.scene.fog = new THREE.Fog(0xe9aa8d, 13, 74);
        const stage = {};

        stage.sky = new THREE.Mesh(new THREE.PlaneGeometry(1, 1), new THREE.ShaderMaterial({
            depthWrite: false, fog: false,
            uniforms: { horizon: { value: .56 }, dim: { value: 0 } },
            vertexShader: 'varying vec2 v;void main(){v=uv;gl_Position=projectionMatrix*modelViewMatrix*vec4(position,1.);}',
            fragmentShader: `varying vec2 v;uniform float horizon,dim;
                vec3 c(float r,float g,float b){return vec3(r,g,b)/255.;}
                void main(){
                    float t=clamp((v.y-horizon)/(1.-horizon),0.,1.);
                    vec3 k=mix(c(255.,206.,160.),c(243.,160.,132.),smoothstep(0.,.3,t));
                    k=mix(k,c(150.,128.,142.),smoothstep(.28,.62,t));
                    k=mix(k,c(43.,78.,104.),smoothstep(.55,1.,t));
                    // dải mây ngang kiểu tranh khắc gỗ
                    float a=smoothstep(.012,0.,abs(t-.50+.02*sin(v.x*9.))-.016)*smoothstep(.02,.16,v.x)*smoothstep(.44,.2,v.x);
                    float b=smoothstep(.012,0.,abs(t-.36+.015*sin(v.x*11.+2.))-.012)*smoothstep(.58,.74,v.x)*smoothstep(1.,.86,v.x);
                    float d=smoothstep(.01,0.,abs(t-.66+.012*sin(v.x*7.))-.01)*smoothstep(.55,.7,v.x)*smoothstep(.95,.8,v.x);
                    k=mix(k,c(255.,222.,196.),(a+b)*.55+d*.3);
                    k=mix(k,k*vec3(.17,.2,.32),dim);
                    gl_FragColor=vec4(k,1.);
                }`
        }));
        stage.sky.renderOrder = -10;
        group.add(stage.sky);

        const radial = canvasTexture(256, (g, size) => {
            const fill = g.createRadialGradient(size / 2, size / 2, 10, size / 2, size / 2, size / 2);
            fill.addColorStop(0, 'rgba(255,170,110,.85)');
            fill.addColorStop(.3, 'rgba(255,150,100,.38)');
            fill.addColorStop(1, 'rgba(255,150,100,0)');
            g.fillStyle = fill; g.fillRect(0, 0, size, size);
        });
        stage.glow = new THREE.Mesh(new THREE.PlaneGeometry(1, 1),
            flat(0xffffff, { map: radial, transparent: true, depthWrite: false }));
        stage.glow.renderOrder = -9;
        stage.sun = new THREE.Mesh(new THREE.CircleGeometry(1, 96), flat(0xd5341f));
        stage.sun.renderOrder = -8;
        group.add(stage.glow, stage.sun);

        // Phú Sĩ và các lớp núi, lớp xa nhạt dần
        stage.fuji = new THREE.Group();
        const slope = new THREE.Shape();
        slope.moveTo(-34, 0); slope.quadraticCurveTo(-11, 4, -3.4, 18.6);
        slope.lineTo(-1.2, 18.1); slope.lineTo(.6, 18.8); slope.lineTo(3.4, 18.2);
        slope.quadraticCurveTo(11, 4, 34, 0); slope.closePath();
        const snow = new THREE.Shape();
        snow.moveTo(-3.4, 18.6); snow.lineTo(-1.2, 18.1); snow.lineTo(.6, 18.8); snow.lineTo(3.4, 18.2);
        snow.quadraticCurveTo(5.4, 14.2, 7, 11.9);
        [[5.1, 13.2], [4.1, 10.7], [2.5, 13], [1, 10.1], [-.7, 12.9], [-2.4, 10.4], [-3.8, 13], [-5.2, 11.4]]
            .forEach(p => snow.lineTo(p[0], p[1]));
        snow.lineTo(-7, 11.9); snow.quadraticCurveTo(-5.4, 14.4, -3.4, 18.6);
        stage.fuji.add(new THREE.Mesh(new THREE.ShapeGeometry(slope, 24), flat(0xb98a8e)));
        const cap = new THREE.Mesh(new THREE.ShapeGeometry(snow, 12), flat(0xffe9da));
        cap.position.z = .3;
        stage.fuji.add(cap);
        group.add(stage.fuji);
        [[-104, 6.2, 0xd98f80, 3], [-88, 4.4, 0xb8746f, 11], [-70, 2.9, 0x8d5f63, 23]].forEach(([z, height, color, seed]) => {
            const ridge = new THREE.Shape();
            ridge.moveTo(-90, -2);
            for (let x = -90; x <= 90; x += 1.5) {
                const centre = .28 + .72 * Math.min(1, Math.abs(x) / 30);
                ridge.lineTo(x, height * centre * (.55 + .28 * Math.sin(x * .16 + seed)
                    + .13 * Math.sin(x * .43 + seed * 2) + .06 * Math.sin(x * 1.3 + seed)));
            }
            ridge.lineTo(90, -2);
            const mesh = new THREE.Mesh(new THREE.ShapeGeometry(ridge), flat(color));
            mesh.position.z = z;
            group.add(mesh);
        });

        const ground = makeMesh(new THREE.PlaneGeometry(260, 130),
            createMaterial(THREE, 0x75705a, { roughness: 1 }), 0, -.06, -45, group);
        ground.rotation.x = -Math.PI / 2;
        ground.castShadow = false;

        // Sân cát cào vân đồng tâm
        const sand = canvasTexture(1024, (g, size) => {
            const mid = size / 2;
            g.fillStyle = '#d9bd98'; g.fillRect(0, 0, size, size);
            for (let r = 14; r < mid; r += 13) {
                g.beginPath(); g.arc(mid, mid, r, 0, 7);
                g.strokeStyle = 'rgba(120,82,60,.34)'; g.lineWidth = 3.2; g.stroke();
                g.beginPath(); g.arc(mid, mid, r + 4, 0, 7);
                g.strokeStyle = 'rgba(255,240,214,.5)'; g.lineWidth = 2.4; g.stroke();
            }
            for (let i = 0; i < 5000; i++) {
                g.fillStyle = random() > .5 ? 'rgba(90,60,45,.13)' : 'rgba(255,245,225,.16)';
                g.fillRect(random() * size, random() * size, 2, 2);
            }
        });
        const court = makeMesh(new THREE.CircleGeometry(3.6, 72),
            createMaterial(THREE, 0xffffff, { map: sand, roughness: 1 }), 0, .012, .35, group);
        court.rotation.x = -Math.PI / 2;
        court.castShadow = false;
        const kerb = new THREE.InstancedMesh(new THREE.BoxGeometry(.46, .1, .2),
            createMaterial(THREE, 0xffffff, { roughness: 1 }), 48);
        const dummy = new THREE.Object3D(), tint = new THREE.Color();
        for (let i = 0; i < 48; i++) {
            const a = i / 48 * Math.PI * 2;
            dummy.position.set(Math.cos(a) * 3.7, .03 + random() * .02, .35 + Math.sin(a) * 3.7);
            dummy.rotation.set(0, -a + Math.PI / 2, 0);
            dummy.scale.set(.94, 1, 1);
            dummy.updateMatrix(); kerb.setMatrixAt(i, dummy.matrix);
            kerb.setColorAt(i, tint.setHex(0x857c78).multiplyScalar(.85 + random() * .3));
        }
        kerb.receiveShadow = true;
        group.add(kerb);
        // Lối đá dẫn tới cổng
        for (let i = 0; i < 11; i++) {
            addBox(group, (random() - .5) * .12, -.03, -4.1 - i * 1.02, 1.7 + random() * .2, .06, .86,
                [0x9b8c82, 0x8f8279, 0xa5968a][i % 3]);
        }
        // Cánh hoa rụng
        const fallen = new THREE.InstancedMesh(new THREE.CircleGeometry(.035, 5),
            new THREE.MeshStandardMaterial({ roughness: 1, side: THREE.DoubleSide }), 380);
        for (let i = 0; i < 380; i++) {
            const left = random() < .62;
            dummy.position.set(left ? -1.5 - random() * 5 : (random() - .3) * 7, .026, 2.6 - random() * 9);
            dummy.rotation.set(-Math.PI / 2 + (random() - .5) * .3, 0, random() * 6);
            dummy.scale.set(.6 + random() * .7, .5 + random() * .4, 1);
            dummy.updateMatrix(); fallen.setMatrixAt(i, dummy.matrix);
            fallen.setColorAt(i, tint.setHex(random() > .5 ? 0xf7b9c4 : 0xe88fa3));
        }
        group.add(fallen);

        stage.torii = buildGate();
        stage.castle = buildTenshu();
        stage.castle.rotation.y = -.42;
        stage.treeL = buildBlossomTree(11, 1);
        stage.treeR = buildBlossomTree(29, -1);
        stage.flagL = buildNobori('#b32d22', 'player');
        stage.flagR = buildNobori('#23476b', 'opponent');
        stage.flagL.rotation.y = .12;
        stage.flagR.scale.x = -1;
        group.add(stage.torii, stage.castle, stage.treeL, stage.treeR, stage.flagL, stage.flagR);
        buildStoneLantern(group, -2.75, -2.7);
        buildStoneLantern(group, 2.75, -2.7);
        createPetals(group);
        if (state.petals) {
            state.petals.points.material.size = .062;
            state.petals.points.material.color.setHex(0xffc4cd);
        }
        // Hậu cảnh xa không cần đổ bóng
        [stage.castle, stage.torii].forEach(part => part.traverse(mesh => {
            mesh.castShadow = false;
            mesh.receiveShadow = false;
        }));
        state.stage = stage;
        resizeRenderer();
    }

    /* ===== Tạo hình nhân vật: vật liệu, phụ kiện, katana và thế thủ ===== */

    const looks = {
        'samurai-warrior': {
            guard: { // Hasso-no-kamae: kiếm dựng bên vai phải
                drop: .085, turn: -.35, lean: .06, head: .3,
                footL: [.13, .3], footR: [-.15, -.3],
                hand: [-.2, 1.24, .2], blade: [-.12, .8, -.42]
            },
            steel: 0xf4efe6, wrap: '#8f1d16', skin: '#f3e6d0', gold: 0xe2a83c
        },
        ronin: {
            guard: { // Gedan-no-kamae: kiếm hạ thấp trước thân
                drop: .1, turn: -.12, lean: .1, head: .02,
                footL: [.13, -.3], footR: [-.13, .3],
                hand: [-.05, .93, .42], blade: [.02, -.3, .95]
            },
            steel: 0xe3eef5, wrap: '#1d3a57', skin: '#efe9dc', gold: 0xb9c0c6
        }
    };

    function characterEnvironment() {
        if (state.reflection) return state.reflection;
        const THREE = state.THREE;
        const room = new THREE.Scene();
        const dome = new THREE.Mesh(new THREE.SphereGeometry(10, 24, 16), new THREE.ShaderMaterial({
            side: THREE.BackSide,
            vertexShader: 'varying vec3 p;void main(){p=normalize(position);gl_Position=projectionMatrix*modelViewMatrix*vec4(position,1.);}',
            fragmentShader: `varying vec3 p;void main(){
                vec3 c=mix(vec3(.95,.42,.2),vec3(.16,.3,.44),smoothstep(0.,.7,p.y));
                c=mix(vec3(.3,.18,.12),c,smoothstep(-.12,.04,p.y));
                c+=vec3(3.,2.5,2.)*smoothstep(.86,.95,dot(p,normalize(vec3(-.4,.6,.7))));
                c+=vec3(3.4,1.3,.5)*smoothstep(.88,.96,dot(p,normalize(vec3(0.,.12,-1.))));
                gl_FragColor=vec4(c,1.);}`
        }));
        room.add(dome);
        const generator = new THREE.PMREMGenerator(state.renderer);
        state.reflection = generator.fromScene(room, .02).texture;
        generator.dispose();
        dome.geometry.dispose();
        dome.material.dispose();
        return state.reflection;
    }

    function crestTexture(background, ink, kind) {
        return canvasTexture(512, (g, size) => {
            g.fillStyle = background; g.fillRect(0, 0, size, size);
            g.strokeStyle = g.fillStyle = ink;
            if (kind === 'waves') { // hoạ tiết sóng seigaiha dọc mép vải
                g.lineWidth = 3;
                for (let row = 0; row < 7; row++) for (let i = -1; i < 9; i++) {
                    const x = i * 64 + (row % 2) * 32, y = size - row * 20;
                    [30, 21, 12].forEach(r => {
                        g.beginPath(); g.arc(x, y, r, 0, 7);
                        g.fillStyle = background; g.fill(); g.stroke();
                    });
                }
                return;
            }
            g.lineWidth = 12; g.strokeRect(14, -30, size - 28, size + 12);
            g.translate(size / 2, size * .36);
            g.lineWidth = 11; g.beginPath(); g.arc(0, 0, 92, 0, 7); g.stroke();
            for (let i = 0; i < 3; i++) {
                g.save(); g.rotate(i * Math.PI * 2 / 3);
                g.beginPath(); g.arc(0, -39, 29, 0, 7); g.fill(); g.restore();
            }
        });
    }

    function setLook(model, id) {
        const THREE = state.THREE;
        const env = characterEnvironment();
        const palette = id === 'ronin' ? {
            Kimono_Grey: [0x426c92, .85], Kimono_Brown: [0xe9dfcd, .8], Kimono_White: [0xfff6e6, .8],
            Hakama_Brown: [0x56616e, .82], Obi_Black: [0xd8c8a4, .8], Tabi_White: [0x26394b, .8],
            Wrap_Light: [0x8b8f92, .9], Straw: [0xe0b469, .85], Lacquer_Brown: [0x14181d, .2, .2],
            Hair_Tie: [0xb5382b, .6]
        } : {
            Lamellar_Red: [0xff8a70, .36, .12], Lacquer_Black: [0x15161a, .2, .3], Lacquer_Red: [0x8f1a12, .22, .2],
            Gilt: [0xf0b548, .26, .95], Kimono_Indigo: [0x3a5f94, .8], Splint: [0xc9ced6, .38, .45],
            Kote: [0xb8c4d6, .5, .2], Tabi_White: [0x1c1d22, .8], Hakama_Black: [0x39404f, .85]
        };
        model.traverse(mesh => {
            if (!mesh.isMesh || !mesh.material) return;
            const material = mesh.material;
            const next = palette[material.name];
            material.envMap = env;
            material.envMapIntensity = .75;
            if (next) {
                material.color.setHex(next[0]);
                material.roughness = next[1];
                material.metalness = next[2] || 0;
            }
            if (material.name === 'Tsuka_Wrap') removeDrawnHilt(mesh);
            if (id !== 'ronin' && material.name === 'Gilt') trimAntennae(mesh);
        });
    }

    // Kiếm đã rút thì bao dài không còn cán: bỏ cụm cán dài nhất trong mô hình gốc.
    function removeDrawnHilt(mesh) {
        const p = mesh.geometry.attributes.position, index = mesh.geometry.index, parent = new Map();
        const key = i => [p.getX(i), p.getY(i), p.getZ(i)].map(n => n.toFixed(4)).join();
        const find = k => { while (parent.get(k) !== k) k = parent.get(k); return k; };
        for (let i = 0; i < index.count; i++) if (!parent.has(key(index.getX(i)))) parent.set(key(index.getX(i)), key(index.getX(i)));
        for (let i = 0; i < index.count; i += 3) {
            const a = find(key(index.getX(i)));
            [1, 2].forEach(k => parent.set(find(key(index.getX(i + k))), a));
        }
        const boxes = new Map(), V = state.THREE.Vector3;
        for (let i = 0; i < index.count; i++) {
            const v = index.getX(i), k = find(key(v));
            if (!boxes.has(k)) boxes.set(k, new state.THREE.Box3());
            boxes.get(k).expandByPoint(new V(p.getX(v), p.getY(v), p.getZ(v)));
        }
        const parts = Array.from(boxes).sort((a, b) => b[1].getSize(new V()).length() - a[1].getSize(new V()).length());
        if (parts.length < 2) return;
        const keep = [];
        for (let i = 0; i < index.count; i += 3) if (find(key(index.getX(i))) !== parts[0][0]) {
            keep.push(index.getX(i), index.getX(i + 1), index.getX(i + 2));
        }
        mesh.geometry.setIndex(keep);
    }

    // Bỏ hai cọng sừng mảnh của mô hình gốc để thay bằng kuwagata mới.
    function trimAntennae(mesh) {
        const p = mesh.geometry.attributes.position, index = mesh.geometry.index, keep = [];
        for (let i = 0; i < index.count; i += 3) {
            const v = [0, 1, 2].map(k => index.getX(i + k));
            const horn = v.some(k => p.getY(k) > 1.835 || (p.getY(k) > 1.74 && p.getZ(k) > .125));
            if (!horn) keep.push(...v);
        }
        mesh.geometry.setIndex(keep);
    }

    // Đặt vật thể theo toạ độ mô hình ở tư thế gốc rồi gắn vào xương.
    function pin(model, boneName, object) {
        model.updateMatrixWorld(true);
        const bone = model.getObjectByName(boneName);
        object.updateMatrix();
        const matrix = bone.matrixWorld.clone().invert().multiply(model.matrixWorld).multiply(object.matrix);
        matrix.decompose(object.position, object.quaternion, object.scale);
        object.traverse(part => { if (part.isMesh) { part.castShadow = true; part.receiveShadow = true; } });
        bone.add(object);
        return object;
    }

    function costumeMaterial(color, roughness, metalness, options) {
        return new state.THREE.MeshStandardMaterial(Object.assign({
            color, roughness, metalness: metalness || 0,
            envMap: characterEnvironment(), envMapIntensity: .8
        }, options));
    }

    function hornGeometry(sign) {
        const THREE = state.THREE;
        const shape = new THREE.Shape();
        shape.moveTo(sign * .012, 0);
        shape.bezierCurveTo(sign * .11, .01, sign * .2, .1, sign * .185, .31);
        shape.bezierCurveTo(sign * .16, .17, sign * .1, .08, sign * .012, .06);
        shape.closePath();
        return new THREE.ExtrudeGeometry(shape, {
            depth: .008, bevelEnabled: true, bevelSize: .004, bevelThickness: .003, bevelSegments: 2, curveSegments: 20
        });
    }

    // Tấm vải mềm: shape(u, v, t) trả về [x, y, z] trong toạ độ mô hình.
    function makeCloth(model, bone, columns, rows, material, shape) {
        const THREE = state.THREE;
        const geometry = new THREE.PlaneGeometry(1, 1, columns, rows);
        const mesh = new THREE.Mesh(geometry, material);
        mesh.frustumCulled = false;
        pin(model, bone, mesh);
        const position = geometry.attributes.position;
        const update = time => {
            let k = 0;
            for (let r = 0; r <= rows; r++) for (let c = 0; c <= columns; c++) {
                const q = shape(c / columns, r / rows, time);
                position.setXYZ(k++, q[0], q[1], q[2]);
            }
            position.needsUpdate = true;
            geometry.computeVertexNormals();
        };
        update(0);
        return update;
    }

    function dressSamurai(model) {
        const THREE = state.THREE;
        const gold = costumeMaterial(0xf0b548, .24, .95);
        const crest = new THREE.Group();
        crest.add(new THREE.Mesh(hornGeometry(1), gold), new THREE.Mesh(hornGeometry(-1), gold));
        const disc = new THREE.Mesh(new THREE.CylinderGeometry(.036, .036, .014, 28), gold);
        disc.rotation.x = Math.PI / 2;
        disc.position.set(0, .035, .012);
        const inner = new THREE.Mesh(new THREE.CylinderGeometry(.022, .022, .018, 24), costumeMaterial(0xb3241a, .3, .2));
        inner.rotation.x = Math.PI / 2;
        inner.position.copy(disc.position);
        crest.add(disc, inner);
        crest.position.set(0, 1.735, .137);
        crest.rotation.x = -.16;
        crest.scale.setScalar(1.12);
        pin(model, 'Head', crest);
        // Vải che gáy
        const collar = new THREE.Mesh(new THREE.CylinderGeometry(.082, .115, .13, 20, 1, true),
            costumeMaterial(0x1a2536, .85, 0, { side: THREE.DoubleSide }));
        collar.position.set(0, 1.5, -.012);
        pin(model, 'Neck', collar);
        const cape = costumeMaterial(0xffffff, .82, 0, {
            map: crestTexture('#7d1512', '#f0c675'), side: THREE.DoubleSide, envMapIntensity: .35
        });
        cape.emissive.setHex(0xffffff); cape.emissiveMap = cape.map; cape.emissiveIntensity = .3;
        const clasp = side => {
            const knob = new THREE.Mesh(new THREE.SphereGeometry(.024, 14, 10), gold);
            knob.position.set(side * .15, 1.43, .075);
            pin(model, 'Chest', knob);
        };
        clasp(1); clasp(-1);
        return [makeCloth(model, 'Chest', 12, 16, cape, (u, v, t) => {
            const x = (u - .5) * 2, spread = .19 + .15 * v;
            const wind = v * v;
            return [x * spread,
                1.45 - .93 * v + .1 * wind + (1 - Math.abs(x)) * .02,
                -.13 + .05 * x * x * (1 - v) - .1 * Math.sqrt(v) - .34 * wind
                    + Math.sin(t * 2.3 - v * 4.5 + x * 1.6) * .05 * v + Math.cos(x * 9) * .018 * v];
        })];
    }

    function dressRonin(model) {
        const THREE = state.THREE;
        // Nón lá: gân tre, vành và lớp đan
        const hat = new THREE.Group();
        const weave = canvasTexture(512, (g, size) => {
            g.fillStyle = '#d9ae66'; g.fillRect(0, 0, size, size);
            for (let y = 0; y < size; y += 10) for (let x = 0; x < size; x += 16) {
                g.fillStyle = (x / 16 + y / 10) % 2 ? 'rgba(110,66,22,.34)' : 'rgba(255,232,176,.3)';
                g.fillRect(x, y, 14, 8);
            }
        });
        weave.wrapS = weave.wrapT = THREE.RepeatWrapping;
        weave.repeat.set(4, 1);
        const profile = [[.004, .152], [.05, .132], [.13, .085], [.22, .03], [.3, -.022], [.305, -.03]]
            .map(p => new THREE.Vector2(p[0], p[1]));
        hat.add(new THREE.Mesh(new THREE.LatheGeometry(profile.reverse(), 40),
            costumeMaterial(0xffffff, .85, 0, { map: weave, side: THREE.DoubleSide })));
        const bamboo = costumeMaterial(0x7a4a1e, .6);
        [[.303, -.026, .008], [.2, .046, .0045], [.1, .105, .0045]].forEach(([r, y, thick]) => {
            const ring = new THREE.Mesh(new THREE.TorusGeometry(r, thick, 6, 48), bamboo);
            ring.rotation.x = Math.PI / 2; ring.position.y = y; hat.add(ring);
        });
        const knob = new THREE.Mesh(new THREE.SphereGeometry(.02, 12, 8), costumeMaterial(0x1c4468, .5));
        knob.position.y = .154; hat.add(knob);
        hat.position.set(0, 1.715, -.005);
        hat.rotation.x = .1;
        pin(model, 'Head', hat);
        model.traverse(mesh => { if (mesh.isMesh && mesh.material.name === 'Straw') mesh.visible = false; });

        // Áo choàng ngắn đi đường, che khớp vai
        const cape = costumeMaterial(0xffffff, .85, 0, {
            map: crestTexture('#1c4468', '#cfe0ea', 'waves'), side: THREE.DoubleSide, envMapIntensity: .35
        });
        cape.map.wrapS = THREE.RepeatWrapping;
        cape.map.repeat.set(2, 1);
        const cloths = [makeCloth(model, 'Chest', 36, 8, cape, (u, v, t) => {
            const gap = .5, a = gap + u * (Math.PI * 2 - gap * 2);
            const rx = .085 + .275 * Math.pow(v, .5), rz = .085 + .165 * Math.pow(v, .55);
            const fold = Math.sin(a * 11) * .009 * v + Math.sin(t * 2 + a * 2) * .008 * v;
            return [Math.sin(a) * (rx + fold), 1.51 - .3 * v - .03 * Math.cos(a) * v, Math.cos(a) * (rz + fold) - .012];
        })];
        // Khăn quàng và hai dải khăn bay
        [[1.505, .098, .034], [1.475, .112, .03]].forEach(([y, r, thick], i) => {
            const roll = new THREE.Mesh(new THREE.TorusGeometry(r, thick, 10, 32), undefined);
            roll.material = costumeMaterial(i ? 0xcbbd9f : 0xe6d9bd, .85, 0, { envMapIntensity: .35 });
            roll.rotation.set(Math.PI / 2 + .12 * (i ? 1 : -1), 0, 0);
            roll.position.set(0, y, 0);
            pin(model, i ? 'Chest' : 'Neck', roll);
        });
        const scarf = costumeMaterial(0xe6d9bd, .85, 0, { emissive: 0x8a7a5e, emissiveIntensity: .55, side: THREE.DoubleSide, envMapIntensity: .35 });
        [[.035, .72, 0], [-.04, .56, 1.7]].forEach(([x0, length, phase]) => {
            cloths.push(makeCloth(model, 'Chest', 3, 18, scarf, (u, v, t) => {
                const wave = Math.sin(t * 3.1 - v * 6 + phase) * .07 * v;
                return [x0 + (u - .5) * (.075 + .05 * v) + Math.sin(t * 1.7 + v * 4 + phase) * .04 * v,
                    1.5 - .2 * v + .06 * Math.sin(v * 3) + wave + (u - .5) * .07 * v, -.1 - length * v];
            }));
        });
        // Tay áo kimono rộng
        ['L', 'R'].forEach(side => {
            const elbow = model.getObjectByName('LowerArm_' + side), hand = model.getObjectByName('Hand_' + side);
            const a = model.worldToLocal(elbow.getWorldPosition(new THREE.Vector3()));
            const b = model.worldToLocal(hand.getWorldPosition(new THREE.Vector3()));
            const axis = b.clone().sub(a), length = axis.length();
            const sleeve = new THREE.Mesh(new THREE.CylinderGeometry(.066, .108, length * .66, 22, 4, true),
                costumeMaterial(0x2b5479, .85, 0, { side: THREE.DoubleSide, envMapIntensity: .35 }));
            sleeve.quaternion.setFromUnitVectors(new THREE.Vector3(0, -1, 0), axis.normalize());
            sleeve.position.copy(a).addScaledVector(axis, length * .33);
            const cuff = new THREE.Mesh(new THREE.TorusGeometry(.108, .006, 6, 28), costumeMaterial(0xf4ead8, .8));
            cuff.rotation.x = Math.PI / 2;
            cuff.position.y = -length * .33;
            sleeve.add(cuff);
            pin(model, 'LowerArm_' + side, sleeve);
        });
        return cloths;
    }

    // Bàn tay gốc xoè cứng: cắt bỏ và thay bằng nắm tay ôm cán kiếm (trục z là trục cán).
    function closeHands(model, id) {
        const THREE = state.THREE;
        const tone = id === 'ronin' ? costumeMaterial(0xd99a6c, .62) : costumeMaterial(0x23242a, .5);
        model.updateMatrixWorld(true);
        ['L', 'R'].forEach(side => {
            const at = name => model.worldToLocal(model.getObjectByName(name + '_' + side).getWorldPosition(new THREE.Vector3()));
            const wrist = at('Hand'), axis = wrist.clone().sub(at('LowerArm')).normalize();
            const point = new THREE.Vector3();
            model.traverse(mesh => {
                if (!mesh.isSkinnedMesh || !['Skin_3', 'Skin_6', 'Leather_Black'].includes(mesh.material.name)) return;
                const p = mesh.geometry.attributes.position, index = mesh.geometry.index, keep = [];
                const cut = v => {
                    point.fromBufferAttribute(p, v).sub(wrist);
                    return point.length() < .3 && point.dot(axis) > .012;
                };
                for (let i = 0; i < index.count; i += 3) {
                    const v = [index.getX(i), index.getX(i + 1), index.getX(i + 2)];
                    if (!v.some(cut)) keep.push(...v);
                }
                mesh.geometry.setIndex(keep);
            });
            const fist = new THREE.Group();
            const palm = new THREE.Mesh(new THREE.SphereGeometry(.04, 18, 14), tone);
            palm.scale.set(.86, .95, 1.12);
            palm.position.set(0, -.012, 0);
            fist.add(palm);
            for (let i = 0; i < 4; i++) {
                const finger = new THREE.Mesh(new THREE.TorusGeometry(.029, .0125, 8, 18, Math.PI * 1.5), tone);
                finger.rotation.z = -.9;
                finger.position.set(0, .006, -.034 + i * .0225);
                fist.add(finger);
            }
            const thumb = new THREE.Mesh(new THREE.CapsuleGeometry(.0125, .035, 4, 10), tone);
            thumb.position.set(.026, .004, .036);
            thumb.rotation.set(.5, 0, .5);
            fist.add(thumb);
            fist.traverse(part => { part.castShadow = part.isMesh; });
            model.getObjectByName('Hand_' + side).add(fist);
        });
    }

    function dressCharacter(model, id) {
        const asset = state.models[id];
        if (!asset.cloths) {
            setLook(model, id);
            closeHands(model, id);
            asset.cloths = id === 'ronin' ? dressRonin(model) : dressSamurai(model);
        }
        return asset.cloths;
    }

    // Tính thế thủ bằng IK hai khúc, trả về góc xoay cục bộ của từng xương.
    function solveGuard(root, profile, id) {
        const THREE = state.THREE;
        const V = THREE.Vector3, Q = THREE.Quaternion;
        const guard = looks[id].guard;
        const bone = key => root.getObjectByName(profile[key]);
        const keys = ['hips', 'spine', 'chest', 'neck', 'head', 'shoulderL', 'elbowL', 'handL', 'shoulderR', 'elbowR',
            'handR', 'thighL', 'kneeL', 'footL', 'thighR', 'kneeR', 'footR'];
        const rootQ = root.getWorldQuaternion(new Q());
        const world = p => root.localToWorld(new V(...p));
        const dir = p => new V(...p).applyQuaternion(rootQ).normalize();
        const refresh = () => root.updateMatrixWorld(true);
        const where = key => bone(key).getWorldPosition(new V());
        const setWorld = (key, q) => {
            const parent = bone(key).parent.getWorldQuaternion(new Q());
            bone(key).quaternion.copy(parent.invert().multiply(q));
            refresh();
        };
        const spin = (key, axis, angle) => setWorld(key,
            new Q().setFromAxisAngle(dir(axis), angle).multiply(bone(key).getWorldQuaternion(new Q())));
        const aim = (key, child, target) => {
            const from = where(child).sub(where(key)).normalize();
            const to = target.clone().sub(where(key)).normalize();
            setWorld(key, new Q().setFromUnitVectors(from, to).multiply(bone(key).getWorldQuaternion(new Q())));
        };
        const reach = (upper, lower, end, target, pole) => {
            const a = where(upper), l1 = a.distanceTo(where(lower)), l2 = where(lower).distanceTo(where(end));
            const line = target.clone().sub(a);
            const d = Math.min(line.length(), (l1 + l2) * .995);
            line.normalize();
            const along = (l1 * l1 - l2 * l2 + d * d) / (2 * d);
            const side = pole.clone().addScaledVector(line, -pole.dot(line)).normalize();
            const joint = a.clone().addScaledVector(line, along)
                .addScaledVector(side, Math.sqrt(Math.max(0, l1 * l1 - along * along)));
            aim(upper, lower, joint);
            aim(lower, end, a.clone().addScaledVector(line, d));
        };
        refresh();
        const feet = {};
        ['footL', 'footR'].forEach(key => {
            const rest = root.worldToLocal(where(key));
            feet[key] = { target: world([guard[key][0], rest.y, guard[key][1]]), q: bone(key).getWorldQuaternion(new Q()) };
        });
        const hips = bone('hips');
        const restPosition = hips.position.clone();
        const lowered = root.worldToLocal(where('hips'));
        lowered.y -= guard.drop;
        hips.position.copy(hips.parent.worldToLocal(root.localToWorld(lowered)));
        refresh();
        spin('hips', [0, 1, 0], guard.turn);
        spin('spine', [1, 0, 0], guard.lean);
        spin('head', [0, 1, 0], guard.head);
        reach('thighL', 'kneeL', 'footL', feet.footL.target, dir([.25, 0, 1]));
        reach('thighR', 'kneeR', 'footR', feet.footR.target, dir([-.25, 0, 1]));
        setWorld('footL', new Q().setFromAxisAngle(dir([0, 1, 0]), guard.footL[1] < 0 ? .5 : .1).multiply(feet.footL.q));
        setWorld('footR', new Q().setFromAxisAngle(dir([0, 1, 0]), guard.footR[1] < 0 ? -.5 : -.1).multiply(feet.footR.q));
        const blade = dir(guard.blade);
        const grip = world(guard.hand);
        const scale = root.getWorldScale(new V()).x;
        reach('shoulderR', 'elbowR', 'handR', grip, dir([-.8, -.7, -.1]));
        reach('shoulderL', 'elbowL', 'handL', grip.clone().addScaledVector(blade, -.17 * scale), dir([.6, -1, 0]));
        ['R', 'L'].forEach(side => {
            const arm = where('hand' + side).sub(where('elbow' + side)).normalize();
            const y = arm.addScaledVector(blade, -arm.dot(blade)).normalize();
            const x = new V().crossVectors(y, blade).normalize();
            setWorld('hand' + side, new Q().setFromRotationMatrix(new THREE.Matrix4().makeBasis(x, y, blade)));
        });
        const pose = { rotation: {}, hips: hips.position.clone().sub(restPosition) };
        keys.forEach(key => {
            const target = bone(key);
            pose.rotation[key] = target.userData.jepsRestQuaternion.clone().invert().multiply(target.quaternion);
            target.quaternion.copy(target.userData.jepsRestQuaternion);
        });
        hips.position.copy(restPosition);
        refresh();
        return pose;
    }

    // Katana mảnh, lưỡi cong, có đường tôi hamon và cán quấn dây.
    function forgeKatana(sword, id, addMesh) {
        const THREE = state.THREE;
        const look = looks[id];
        const steel = costumeMaterial(look.steel, .16, .95, { envMapIntensity: 1.5 });
        const dark = costumeMaterial(0x59636c, .3, .9, { envMapIntensity: 1.1 });
        const gold = costumeMaterial(look.gold, .26, .95);
        const length = .98, curve = z => -.055 * z * z / (length * length);
        const blade = (inner, outer, depth, material) => {
            const shape = new THREE.Shape();
            const steps = 26;
            for (let i = 0; i <= steps; i++) {
                const z = length * i / steps;
                shape[i ? 'lineTo' : 'moveTo'](curve(z) + inner, Math.min(z, length));
            }
            for (let i = steps; i >= 0; i--) {
                const z = length * i / steps;
                const point = Math.min(1, (length - z) / .07);
                shape.lineTo(curve(z) + inner + (outer - inner) * Math.sqrt(Math.max(.02, point)) * (1 - .22 * z / length), z);
            }
            const geometry = new THREE.ExtrudeGeometry(shape, {
                depth, bevelEnabled: true, bevelSize: .0015, bevelThickness: .0025, bevelSegments: 1
            });
            geometry.translate(0, 0, -depth / 2);
            geometry.rotateX(Math.PI / 2);
            return addMesh(new THREE.Mesh(geometry, material));
        };
        blade(-.018, .02, .006, steel).position.z = .06;
        blade(-.022, -.006, .0095, dark).position.z = .06;
        const habaki = addMesh(new THREE.Mesh(new THREE.BoxGeometry(.045, .016, .035), gold));
        habaki.position.z = .07;
        const tsuba = addMesh(new THREE.Mesh(new THREE.CylinderGeometry(.058, .058, .011, 32), gold));
        tsuba.rotation.x = Math.PI / 2;
        tsuba.position.z = .048;
        const ito = canvasTexture(256, (g, size) => {
            g.fillStyle = look.skin; g.fillRect(0, 0, size, size);
            g.strokeStyle = look.wrap; g.lineWidth = 34;
            for (let i = -2; i < 6; i++) {
                g.beginPath(); g.moveTo(0, i * 64); g.lineTo(size, i * 64 + 128); g.stroke();
                g.beginPath(); g.moveTo(0, i * 64 + 128); g.lineTo(size, i * 64); g.stroke();
            }
        });
        ito.wrapS = ito.wrapT = THREE.RepeatWrapping;
        ito.repeat.set(1, 2);
        const handle = addMesh(new THREE.Mesh(new THREE.CylinderGeometry(.019, .018, .3, 16),
            costumeMaterial(0xffffff, .8, 0, { map: ito })));
        handle.rotation.x = Math.PI / 2;
        handle.scale.x = 1.25;
        handle.position.z = -.105;
        const cap = addMesh(new THREE.Mesh(new THREE.SphereGeometry(.022, 14, 10), gold));
        cap.position.z = -.257;
    }

    /* ===== Chiêu thức: tối cảnh, tụ chiêu, ba nhịp đánh, đòn kết liễu =====
       Mỗi lần gọi attack() là đúng một đòn: chỉ báo 'jeps-impact' một lần để trừ máu. */

    const homeX = actor => (actor.side === 'player' ? -1 : 1) * state.spread;
    const ease = t => 1 - Math.pow(1 - t, 3);

    // Nhân vật → bốn chiêu dùng luân phiên
    const skillBook = {
        'samurai-warrior': [
            { name: '飛燕斬', kind: 'waves', color: 0xffc65c, light: 0xfff3cf, clips: ['QuickSlash', 'QuickSlash', 'HeavySlash'] },
            { name: '一刀両断', kind: 'dash', color: 0xffe08a, light: 0xffffff, clips: ['QuickSlash', 'QuickSlash', 'HeavySlash'] },
            { name: '紅蓮斬', kind: 'fire', color: 0xff6a1f, light: 0xffe08a, clips: ['QuickSlash', 'ThrustAttack', 'HeavySlash'] },
            { name: '桜花乱舞', kind: 'dash', petals: true, color: 0xff8fb8, light: 0xffe3ee, clips: ['QuickSlash', 'QuickSlash', 'HeavySlash'] }
        ],
        ronin: [
            { name: '雷鳴', kind: 'thunder', color: 0x4aa8ff, light: 0xe3f4ff, clips: ['HighGuard', 'ThrustAttack', 'HeavySlash'] },
            { name: '氷柱', kind: 'ice', color: 0x4fd0ff, light: 0xe9fbff, clips: ['QuickSlash', 'ThrustAttack', 'HeavySlash'] },
            { name: '疾風', kind: 'waves', color: 0x3fe0b0, light: 0xdffff3, clips: ['QuickSlash', 'QuickSlash', 'HeavySlash'] },
            { name: '呪符', kind: 'charms', color: 0xa86bff, light: 0xf1e2ff, clips: ['HighGuard', 'ThrustAttack', 'HeavySlash'] }
        ]
    };

    function createStrikeEffects() {
        const THREE = state.THREE;
        const fx = {
            tasks: [], tweens: [], queue: [], busy: false, puffs: [], leaves: [], turn: {},
            freezeUntil: 0, punch: null, dim: 0, dimTo: 0, tint: new THREE.Color(0xffffff)
        };
        state.fx = fx;
        const paint = (options, additive) => new THREE.MeshBasicMaterial(Object.assign({
            transparent: true, depthWrite: false, side: THREE.DoubleSide, toneMapped: false, fog: false,
            blending: additive ? THREE.AdditiveBlending : THREE.NormalBlending
        }, options));
        fx.paint = paint;

        // Khói / lửa vẽ khối kiểu hoạt hình
        const ball = new THREE.IcosahedronGeometry(1, 3);
        for (let i = 0; i < 40; i++) {
            const mesh = new THREE.Mesh(ball, new THREE.ShaderMaterial({
                transparent: true, depthWrite: false,
                uniforms: { alpha: { value: 0 }, a: { value: new THREE.Color() }, b: { value: new THREE.Color() }, c: { value: new THREE.Color() } },
                vertexShader: 'varying vec3 n;void main(){n=normalize(normalMatrix*normal);gl_Position=projectionMatrix*modelViewMatrix*vec4(position,1.);}',
                fragmentShader: `varying vec3 n;uniform float alpha;uniform vec3 a,b,c;void main(){
                    float l=dot(normalize(n),normalize(vec3(-.35,.8,.5)));
                    vec3 k=mix(a,b,smoothstep(-.02,.02,l));k=mix(k,c,smoothstep(.62,.66,l));
                    gl_FragColor=vec4(k,alpha);
                    #include <colorspace_fragment>
                }`
            }));
            mesh.visible = false;
            mesh.renderOrder = 5;
            state.scene.add(mesh);
            fx.puffs.push({ mesh, life: 0 });
        }
        const shard = new THREE.BufferGeometry();
        shard.setAttribute('position', new THREE.Float32BufferAttribute([0, .16, 0, .036, .02, .012, 0, -.13, 0, -.036, .02, .012], 3));
        shard.setIndex([0, 1, 2, 0, 2, 3]);
        for (let i = 0; i < 70; i++) {
            const mesh = new THREE.Mesh(shard, new THREE.MeshBasicMaterial({ side: THREE.DoubleSide, toneMapped: false, fog: false }));
            mesh.visible = false;
            mesh.renderOrder = 6;
            state.scene.add(mesh);
            fx.leaves.push({ mesh, life: 0, v: new THREE.Vector3(), spin: new THREE.Vector3() });
        }

        // Hoạ tiết dùng chung
        const tex = fx.tex = {};
        tex.glow = canvasTexture(256, (g, s) => {
            const f = g.createRadialGradient(s / 2, s / 2, 0, s / 2, s / 2, s / 2);
            f.addColorStop(0, '#fff'); f.addColorStop(.22, 'rgba(255,255,255,.85)');
            f.addColorStop(.5, 'rgba(255,255,255,.22)'); f.addColorStop(1, 'rgba(255,255,255,0)');
            g.fillStyle = f; g.fillRect(0, 0, s, s);
        });
        tex.star = canvasTexture(512, (g, s) => {
            g.translate(s / 2, s / 2);
            const f = g.createRadialGradient(0, 0, 0, 0, 0, 130);
            f.addColorStop(0, '#fff'); f.addColorStop(.45, 'rgba(255,255,255,.8)'); f.addColorStop(1, 'rgba(255,255,255,0)');
            g.fillStyle = f; g.fillRect(-256, -256, 512, 512);
            g.fillStyle = '#fff';
            for (let i = 0; i < 16; i++) {
                const long = [250, 120, 180, 95][i % 4];
                g.save(); g.rotate(i * Math.PI / 8 + (i % 3) * .07);
                g.beginPath(); g.moveTo(-9, 0); g.lineTo(0, -long); g.lineTo(9, 0); g.fill(); g.restore();
            }
        });
        tex.ring = canvasTexture(512, (g, s) => {
            g.strokeStyle = '#fff'; g.shadowColor = '#fff'; g.shadowBlur = 22;
            g.lineWidth = 16; g.beginPath(); g.arc(s / 2, s / 2, 222, 0, 7); g.stroke();
            g.lineWidth = 4; g.beginPath(); g.arc(s / 2, s / 2, 196, 0, 7); g.stroke();
        });
        tex.dome = canvasTexture(512, (g, s) => {
            const f = g.createRadialGradient(s / 2, s / 2, 90, s / 2, s / 2, 250);
            f.addColorStop(0, 'rgba(255,255,255,0)'); f.addColorStop(.78, 'rgba(255,255,255,.2)');
            f.addColorStop(.93, 'rgba(255,255,255,.95)'); f.addColorStop(1, 'rgba(255,255,255,0)');
            g.fillStyle = f; g.fillRect(0, 0, s, s);
        });
        tex.sigil = canvasTexture(1024, (g, s) => {
            g.translate(s / 2, s / 2);
            g.strokeStyle = g.fillStyle = '#fff'; g.shadowColor = '#fff'; g.shadowBlur = 14;
            [[490, 9], [462, 3], [372, 5], [226, 5], [206, 2]].forEach(([r, w]) => { g.lineWidth = w; g.beginPath(); g.arc(0, 0, r, 0, 7); g.stroke(); });
            g.lineWidth = 5;
            [0, Math.PI / 4].forEach(turn => {
                g.beginPath();
                for (let i = 0; i < 4; i++) g.lineTo(Math.cos(turn + i * Math.PI / 2) * 372, Math.sin(turn + i * Math.PI / 2) * 372);
                g.closePath(); g.stroke();
            });
            g.font = '700 62px serif'; g.textAlign = 'center'; g.textBaseline = 'middle';
            [...'一二三四五六七八九十百千'].forEach((c, i) => { g.save(); g.rotate(i * Math.PI / 6); g.translate(0, -417); g.fillText(c, 0, 0); g.restore(); });
        });
        tex.beam = canvasTexture(256, (g, s) => {
            const f = g.createLinearGradient(0, 0, s, 0);
            f.addColorStop(0, 'rgba(255,255,255,0)'); f.addColorStop(.36, 'rgba(255,255,255,.5)');
            f.addColorStop(.5, '#fff'); f.addColorStop(.64, 'rgba(255,255,255,.5)'); f.addColorStop(1, 'rgba(255,255,255,0)');
            g.fillStyle = f; g.fillRect(0, 0, s, s);
        });
        tex.bolt = canvasTexture(256, (g, s) => {
            const f = g.createLinearGradient(0, 0, s, 0);
            f.addColorStop(0, 'rgba(255,255,255,0)'); f.addColorStop(.8, 'rgba(255,255,255,.75)'); f.addColorStop(1, '#fff');
            g.fillStyle = f; g.beginPath(); g.moveTo(0, s / 2); g.quadraticCurveTo(s * .7, s * .3, s * .86, s * .18);
            g.arc(s * .84, s / 2, s * .16, -1.5, 1.5); g.quadraticCurveTo(s * .7, s * .7, 0, s / 2); g.fill();
        });
        tex.charm = canvasTexture(256, (g, s) => {
            g.fillStyle = '#fff6e6'; g.fillRect(64, 0, 128, s);
            g.strokeStyle = g.fillStyle = '#c8261b'; g.lineWidth = 7; g.strokeRect(75, 11, 106, s - 22);
            g.font = '800 78px serif'; g.textAlign = 'center'; g.fillText('封', 128, 100); g.fillText('印', 128, 190);
            g.fillRect(100, 212, 56, 7);
        });

        const crescent = new THREE.Shape();
        crescent.absarc(0, 0, 1, -1.25, 1.25, false);
        crescent.absarc(-.34, 0, 1.0, 1.08, -1.08, true);
        crescent.closePath();
        fx.crescent = new THREE.ShapeGeometry(crescent, 32);
        fx.square = new THREE.PlaneGeometry(1, 1);
        fx.spike = new THREE.ConeGeometry(.5, 1, 5).translate(0, .5, 0);
        fx.white = new THREE.MeshMatcapMaterial({
            side: THREE.DoubleSide, toneMapped: false, fog: false,
            matcap: canvasTexture(256, (g, s) => {
                g.fillStyle = '#2a2230'; g.fillRect(0, 0, s, s);
                g.fillStyle = '#efe6ee'; g.beginPath(); g.arc(128, 128, 112, 0, 7); g.fill();
                g.fillStyle = '#fff'; g.beginPath(); g.arc(124, 120, 98, 0, 7); g.fill();
            })
        });
        // Hai đèn có sẵn từ đầu để không phải biên dịch lại shader giữa trận
        fx.lamps = [0, 1].map(() => {
            const lamp = new THREE.PointLight(0xffffff, 0, 6, 1.3);
            state.scene.add(lamp);
            return lamp;
        });
        fx.flash = document.createElement('div');
        fx.flash.style.cssText = 'position:absolute;inset:0;pointer-events:none;background:#fff;opacity:0';
        state.renderer.domElement.after(fx.flash);
        // Dựng sẵn tấm chữ tên chiêu
        fx.labels = {};
        Object.values(skillBook).flat().forEach(skill => skillLabel(skill.name));
        skillLabel('会心の一撃');
    }

    function skillLabel(text) {
        const fx = state.fx;
        return fx.labels[text] || (fx.labels[text] = canvasTexture(1024, (g, s) => {
            g.translate(s / 2, s / 2); g.rotate(-.05);
            g.font = `800 ${Math.min(220, 900 / text.length)}px 'Shippori Mincho B1','Noto Serif JP','Yu Mincho',serif`;
            g.textAlign = 'center'; g.textBaseline = 'middle'; g.lineJoin = 'round';
            g.strokeStyle = '#2a1408'; g.lineWidth = 34; g.strokeText(text, 0, 0);
            const f = g.createLinearGradient(0, -110, 0, 110);
            f.addColorStop(0, '#fff6b8'); f.addColorStop(.5, '#ffd02e'); f.addColorStop(1, '#f08a12');
            g.fillStyle = f; g.fillText(text, 0, 0);
        }));
    }

    /* ----- Bộ công cụ nhỏ ----- */

    function after(seconds, run) {
        state.fx.tasks.push({ at: performance.now() + seconds * 1000, run });
    }

    function tween(seconds, step, done) {
        state.fx.tweens.push({ from: performance.now(), length: seconds * 1000, step, done });
        step(0);
    }

    // Vật thể sống trong một khoảng rồi tự gỡ
    function show(object, seconds, step) {
        state.scene.add(object);
        const drop = () => {
            state.scene.remove(object);
            object.traverse(part => part.material && part.material.dispose());
        };
        tween(seconds, t => step(object, t), drop);
        return object;
    }

    function plate(map, color, additive = true) {
        const mesh = new state.THREE.Mesh(state.fx.square, state.fx.paint({ map, color }, additive));
        mesh.renderOrder = 7;
        return mesh;
    }

    function smoke(x, z, amount, size, tones = [0x6b5574, 0x998099, 0xc7b3c9], y = .18, spread = 1.4) {
        state.fx.puffs.filter(puff => puff.life <= 0).slice(0, amount).forEach((puff, i) => {
            const turn = i * 2.4 + Math.random(), out = .12 + Math.random() * .3;
            puff.x = x + Math.cos(turn) * out;
            puff.y = y + spread * ((i + Math.random() * .6) / amount);
            puff.z = z + Math.sin(turn) * out * .6 + .1;
            puff.dx = Math.cos(turn) * (.3 + Math.random() * .4);
            puff.dy = .15 + Math.random() * .35;
            puff.size = size * (.17 + Math.random() * .14);
            puff.stretch = .8 + Math.random() * .45;
            puff.life = puff.total = .34 + Math.random() * .24;
            const u = puff.mesh.material.uniforms;
            u.a.value.setHex(tones[0]); u.b.value.setHex(tones[1]); u.c.value.setHex(tones[2]);
        });
    }
    const flame = [0xe2380c, 0xff9a1f, 0xfff0a0];

    function scatter(x, y, z, amount, force, tones) {
        state.fx.leaves.filter(leaf => leaf.life <= 0).slice(0, amount).forEach((leaf, i) => {
            const turn = Math.random() * Math.PI * 2, speed = force * (.5 + Math.random());
            leaf.mesh.material.color.setHex(tones[i % tones.length]);
            leaf.mesh.position.set(x + Math.cos(turn) * .2, y + (Math.random() - .5) * .7, z + .2 + Math.random() * .3);
            leaf.v.set(Math.cos(turn) * speed, .8 + Math.random() * 2, Math.random() * .5);
            leaf.spin.set(Math.random() * 9 - 4.5, Math.random() * 9 - 4.5, Math.random() * 9 - 4.5);
            leaf.mesh.scale.setScalar(.55 + Math.random() * .7);
            leaf.life = .7 + Math.random() * .6;
        });
    }
    const shardTones = skill => skill.petals ? [0xffc2d6, 0xff8fb8, 0xffffff]
        : skill.kind === 'waves' && skill.color === 0x3fe0b0 ? [0x7ed348, 0x4fa83a, 0xc8f59a] : [skill.color, skill.light, 0xffffff];

    function flashWhite(actor, seconds) {
        if (actor.flashed) return;
        actor.flashed = [];
        actor.root.traverse(mesh => {
            if (!mesh.isMesh || !mesh.visible) return;
            actor.flashed.push([mesh, mesh.material]);
            mesh.material = state.fx.white;
        });
        after(seconds, () => restoreColour(actor));
    }

    function restoreColour(actor) {
        (actor.flashed || []).forEach(([mesh, material]) => { mesh.material = material; });
        actor.flashed = null;
    }

    function lamp(index, color, x, y, power, seconds) {
        const light = state.fx.lamps[index];
        light.color.setHex(color);
        light.position.set(x, y, 1.9);
        const key = light.userData.key = {};
        tween(seconds, t => { if (light.userData.key === key) light.intensity = power * Math.min(1, (1 - t) * 3); });
    }

    function burst(x, y, z, skill, size) {
        const star = plate(state.fx.tex.star, skill.light);
        const halo = plate(state.fx.tex.glow, skill.color);
        star.position.set(x, y, z + .25);
        halo.position.set(x, y, z + .2);
        star.rotation.z = Math.random() * 3;
        star.material.depthTest = halo.material.depthTest = false;
        show(star, .3, (o, t) => { o.scale.setScalar(size * (.5 + .7 * ease(t))); o.material.opacity = 1 - t * t; });
        show(halo, .36, (o, t) => { o.scale.setScalar(size * 1.5 * (.6 + .5 * t)); o.material.opacity = .85 * (1 - t); });
    }

    function label(text, x, y, size, seconds) {
        const board = plate(skillLabel(text), 0xffffff, false);
        board.renderOrder = 12;
        board.material.depthTest = false;
        show(board, seconds, (o, t) => {
            o.position.set(x, y + .16 * ease(t), 1.5);
            o.scale.setScalar(size * (t < .1 ? 1.5 - t * 5 : 1));
            o.material.opacity = Math.min(1, t * 12, (1 - t) * 4);
        });
    }

    // Tia sét gấp khúc, đổi hình liên tục
    function lightning(from, to, skill, seconds, width) {
        const THREE = state.THREE, parts = 13;
        const group = new THREE.Group();
        const layers = [[width * 7, skill.color, .22], [width * 3, skill.color, .6], [width, 0xffffff, 1]].map(([w, color, opacity]) => {
            const geometry = new THREE.BufferGeometry();
            geometry.setAttribute('position', new THREE.BufferAttribute(new Float32Array((parts + 1) * 6), 3));
            const index = [];
            for (let i = 0; i < parts; i++) index.push(i * 2, i * 2 + 1, i * 2 + 2, i * 2 + 1, i * 2 + 3, i * 2 + 2);
            geometry.setIndex(index);
            const mesh = new THREE.Mesh(geometry, state.fx.paint({ color, opacity }, true));
            mesh.frustumCulled = false;
            mesh.renderOrder = 8;
            group.add(mesh);
            return { mesh, w, opacity };
        });
        const dx = to[0] - from[0], dy = to[1] - from[1], length = Math.hypot(dx, dy) || 1;
        const nx = -dy / length, ny = dx / length;
        let shape = -1;
        show(group, seconds, (o, t) => {
            const step = Math.floor(t * seconds / .05);
            if (step !== shape) {
                shape = step;
                const bend = Array.from({ length: parts + 1 }, (_, i) => i === 0 || i === parts ? 0 : (Math.random() - .5) * length * .13);
                layers.forEach(({ mesh, w }) => {
                    const p = mesh.geometry.attributes.position;
                    for (let i = 0; i <= parts; i++) {
                        const k = i / parts, x = from[0] + dx * k + nx * bend[i], y = from[1] + dy * k + ny * bend[i];
                        p.setXYZ(i * 2, x + nx * w, y + ny * w, 1);
                        p.setXYZ(i * 2 + 1, x - nx * w, y - ny * w, 1);
                    }
                    p.needsUpdate = true;
                });
            }
            layers.forEach(({ mesh, opacity }) => { mesh.material.opacity = opacity * Math.min(1, (1 - t) * 3) * (.7 + Math.random() * .3); });
            if (t >= 1) layers.forEach(({ mesh }) => mesh.geometry.dispose());
        });
    }

    function sigil(x, y, color, size, seconds) {
        const disc = plate(state.fx.tex.sigil, color);
        disc.rotation.order = 'YXZ';
        disc.rotation.x = -Math.PI / 2 + (y > 1 ? .1 : 0);
        disc.position.set(x, y, .55);
        show(disc, seconds, (o, t) => {
            o.rotation.z = t * seconds * 1.5;
            o.scale.setScalar(size * (.35 + .65 * ease(Math.min(1, t * 5))));
            o.material.opacity = .95 * Math.min(1, t * 8, (1 - t) * 5);
        });
    }

    function groundRing(x, color, size, seconds) {
        const ring = plate(state.fx.tex.ring, color);
        ring.rotation.x = -Math.PI / 2;
        ring.position.set(x, .04, .55);
        show(ring, seconds, (o, t) => { o.scale.setScalar(size * (.2 + .8 * ease(t))); o.material.opacity = 1 - t; });
    }

    function volley(x0, x1, height, skill, seconds) {
        [.34, 0, -.34].forEach((offset, i) => {
            const orb = plate(state.fx.tex.bolt, i === 1 ? skill.light : skill.color, false);
            const way = Math.sign(x1 - x0);
            show(orb, seconds, (o, t) => {
                o.position.set(x0 + (x1 - x0) * t, height + offset * Math.sin(Math.PI * (.25 + .6 * t)) * 1.1, 1);
                o.scale.set(way * (.9 + .6 * t), .46, 1);
                o.material.opacity = Math.min(1, t * 6);
            });
        });
    }

    function wave(x0, x1, height, skill, seconds, size) {
        const way = Math.sign(x1 - x0);
        [[1, skill.color, .8], [.86, 0xffffff, 1]].forEach(([k, color, opacity]) => {
            const blade = new state.THREE.Mesh(state.fx.crescent, state.fx.paint({ color }, false));
            blade.renderOrder = 8;
            show(blade, seconds, (o, t) => {
                o.position.set(x0 + (x1 - x0) * t - way * .55, height, 1);
                o.rotation.z = way * (.35 - t * .5);
                o.scale.set(way * size * k * .75, size * k, 1);
                o.material.opacity = opacity * Math.min(1, t * 6, (1 - t) * 6);
            });
        });
    }

    // Vệt chém tại chỗ người trúng đòn
    function slashMark(x, y, way, skill, angle, size) {
        [[1, skill.color], [.82, 0xffffff]].forEach(([k, color]) => {
            const mark = new state.THREE.Mesh(state.fx.crescent, state.fx.paint({ color }, false));
            mark.material.depthTest = false;
            mark.renderOrder = 8;
            mark.position.set(x - way * size * .6, y, 1);
            show(mark, .24, (o, t) => {
                o.rotation.z = way * (angle + t * .5);
                o.scale.set(way * size * k, size * k * (1 + t * .15), 1);
                o.material.opacity = 1 - t * t;
            });
        });
    }

    function iceSpikes(x, skill, amount, height, seconds) {
        for (let i = 0; i < amount; i++) {
            const spike = new state.THREE.Mesh(state.fx.spike, new state.THREE.MeshStandardMaterial({
                color: 0x9fe4ff, emissive: skill.color, emissiveIntensity: .45, roughness: .2,
                transparent: true, flatShading: true, toneMapped: false, fog: false
            }));
            const turn = i / amount * Math.PI * 2, tall = height * (.65 + .5 * ((i * 7) % 5) / 5);
            spike.position.set(x + Math.cos(turn) * .52, 0, .6 + Math.sin(turn) * .4);
            spike.rotation.set(Math.sin(turn) * .18, turn, -Math.cos(turn) * .24);
            show(spike, seconds, (o, t) => {
                const grow = ease(Math.min(1, t * 7));
                o.scale.set(.27, Math.max(.001, tall * grow), .27);
                o.material.opacity = .9 * Math.min(1, (1 - t) * 4);
            });
        }
    }

    function charmFan(x, way, seconds) {
        for (let i = 0; i < 9; i++) {
            const card = plate(state.fx.tex.charm, 0xffffff, false);
            card.renderOrder = 4;
            show(card, seconds, (o, t) => {
                const open = ease(Math.min(1, t * 6)), a = (i - 4) * .3 * open;
                o.position.set(x + Math.sin(a) * .95, 1.12 + Math.cos(a) * .95 + Math.sin(t * 9 + i) * .02, .1);
                o.rotation.z = -a;
                o.scale.set(.62, .5, 1);
                o.material.opacity = Math.min(1, t * 8, (1 - t) * 5);
            });
        }
    }

    /* ----- Phản ứng của người trúng đòn ----- */

    function fallTo(actor, amount, seconds) {
        const from = actor.fall || 0;
        const key = actor.fallKey = {};
        tween(seconds, t => {
            if (actor.fallKey !== key) return;
            const k = amount > from ? t * t * (3 - 2 * t) : ease(t);
            actor.fall = from + (amount - from) * k;
            actor.hop = amount > from ? Math.sin(Math.PI * t) * .34 : 0;
        });
    }

    function applyFall(actor) {
        const amount = actor.fall || 0;
        const back = actor.side === 'player' ? 1 : -1; // ngã ngửa về phía sau
        actor.root.rotation.order = 'ZYX';
        actor.root.rotation.z = back * amount * 1.5;
        actor.root.position.y = amount * .24 + (actor.hop || 0);
        actor.root.position.x += back * amount * .62 - back * (actor.pushed || 0);
    }

    function hit(target, way, skill, y, size) {
        const now = performance.now(), fx = state.fx;
        const x = target.baseX - way * .1;
        flashWhite(target, .11);
        burst(x, y, target.baseZ, skill, size);
        scatter(x, y, target.baseZ, 8, 1.7, shardTones(skill));
        fx.freezeUntil = now + 60;
        if (!target.fall) {
            target.animation.play('HeavyHit');
            tween(.3, t => { target.pushed = .2 * Math.sin(Math.PI * t); });
        }
        state.cameraShake = null;
        fx.punch = { startedAt: now, x: target.baseX * .1, push: .22, length: 300 };
        lamp(1, skill.color, x, 1.2, 9, .35);
        if (skill.kind === 'fire') smoke(x, target.baseZ, 7, 1.1, flame, y - .35, .7);
    }

    // Đòn kết liễu: chớp trắng, cột sáng, vòm và vòng sóng; đây là lúc trừ máu
    function finish(side, target, way, skill, heavy) {
        const fx = state.fx, now = performance.now(), x = target.baseX + (heavy ? way * .35 : 0);
        fx.freezeUntil = now + 110;
        flashWhite(target, .16);
        burst(x, heavy ? .6 : 1.2, target.baseZ, skill, heavy ? 3 : 2);
        scatter(x, .8, target.baseZ, skill.petals ? 34 : 18, 2.4, shardTones(skill));
        lamp(1, skill.color, x, 1.1, 18, .7);
        fx.punch = { startedAt: now, x: target.baseX * .22, push: .6, length: 560 };
        if (heavy) {
            tween(.24, t => { fx.flash.style.opacity = .62 * (1 - t); }, () => { fx.flash.style.opacity = 0; });
            const pillar = plate(fx.tex.beam, skill.light), core = plate(fx.tex.beam, 0xffffff);
            [[pillar, 1.1], [core, .42]].forEach(([beam, w]) => {
                beam.position.set(x, 3, .7);
                show(beam, .55, (o, t) => { o.scale.set(w * (1 - t * .85), 6, 1); o.material.opacity = 1 - t * t; });
            });
            const dome = plate(fx.tex.dome, skill.color);
            dome.position.set(x, .55, .9);
            show(dome, .5, (o, t) => { o.scale.setScalar(2.6 * (.4 + .6 * ease(t))); o.material.opacity = 1 - t * t; });
            sigil(x, 2.5, skill.color, 1.7, .75);
            label('会心の一撃', target.baseX * .6, 1.5, 1.6, .8);
        }
        groundRing(x, skill.light, heavy ? 4.4 : 2.6, .6);
        if (skill.kind === 'fire') smoke(x, target.baseZ, 16, 1.7, flame, .1, 1.5);
        if (skill.kind === 'ice') iceSpikes(x, skill, 9, 1.5, .8);
        container.dispatchEvent(new CustomEvent('jeps-impact', { detail: { side } }));
    }

    /* ----- Trình tự một đòn ----- */

    function beginStrike(side, move) {
        const fx = state.fx;
        fx.queue.push([side, move]);
        if (!fx.busy) nextStrike();
        scheduleRender();
    }

    function strikeImpact(event) { // chỉ dùng khi máy bật "giảm chuyển động"
        state.slash.visible = false;
        container.dispatchEvent(new CustomEvent('jeps-impact', { detail: { side: event.side } }));
    }

    function nextStrike() {
        const fx = state.fx, next = fx.queue.shift();
        fx.busy = Boolean(next);
        if (!next) { fx.dimTo = 0; return; }
        const [side, move] = next;
        if (reducedMotion) { performStrike(side, move); after(.9, nextStrike); return; }
        const actor = actorByName(side === 'OPPONENT' ? 'opponent' : 'player');
        const target = actorByName(side === 'OPPONENT' ? 'player' : 'opponent');
        cancelIntro(actor);
        cancelIntro(target);
        const book = skillBook[actor.modelId] || skillBook.ronin;
        const turn = fx.turn[side] = (fx.turn[side] ?? -1) + 1;
        const skill = book[turn % book.length];
        // Còn đòn đang chờ thì đánh gọn một nhịp, để hình không trễ so với câu hỏi
        (fx.queue.length ? quickStrike : fullStrike)(side, actor, target, skill);
    }

    function launch(actor, target, way, skill, beat, seconds) {
        const from = actor.baseX + way * .5, to = target.baseX - way * .15, y = beat > 1 ? .7 : 1.15;
        actor.animation.play(skill.clips[beat - 1]);
        if (skill.kind === 'waves') {
            wave(from, to, y, skill, seconds, beat === 3 ? 1.15 : .78);
            if (beat === 3) wave(from - way * .4, to - way * .2, y + .1, skill, seconds, .7);
        } else if (skill.kind === 'thunder') {
            if (beat === 2) lightning([from, 1.35], [to, .55], skill, .3, .02);
            else {
                lightning([target.baseX - .5, 4.6], [target.baseX - .1, .1], skill, .42, .03);
                lightning([target.baseX + .55, 4.6], [target.baseX + .1, .1], skill, .42, .024);
            }
        } else volley(from, to, y, skill, seconds);
    }

    function gather(actor, way, skill, seconds) {
        const x = actor.baseX;
        lamp(0, skill.color, x, 1.3, 10, seconds);
        const aura = plate(state.fx.tex.glow, skill.color);
        aura.rotation.x = -Math.PI / 2;
        aura.position.set(x, .03, .55);
        show(aura, seconds, (o, t) => { o.scale.setScalar(2.6); o.material.opacity = .8 * Math.min(1, t * 8, (1 - t) * 4); });
        if (skill.kind === 'charms') charmFan(x, way, seconds);
        else if (skill.kind === 'thunder') { sigil(x, 2.45, skill.color, 1.5, seconds); lightning([x, 2.45], [x + way * .3, 1.4], skill, seconds * .8, .014); }
        else if (skill.kind === 'ice') { sigil(x, .05, skill.color, 2.7, seconds); iceSpikes(x - way * .1, skill, 6, .6, seconds); }
        else if (skill.kind === 'fire') {
            sigil(x, .05, skill.color, 2.7, seconds);
            for (let k = 0; k < 4; k++) after(k * .28, () => smoke(x - way * .2, .3, 6, .9, flame, 0, .6));
        } else if (skill.kind === 'waves') [0, .22].forEach(wait => after(wait, () => groundRing(x, skill.color, 2.6, .6)));
    }

    function fullStrike(side, actor, target, skill) {
        const fx = state.fx, way = actor.side === 'player' ? 1 : -1, home = homeX(actor);
        const dash = skill.kind === 'dash';
        fx.dimTo = 1;
        fx.tint.setHex(skill.color);
        if (dash) {
            // Biến mất trong khói rồi hiện ra sát đối thủ
            smoke(home, actor.baseZ, 12, 1.1);
            after(.05, () => { actor.root.visible = false; });
            after(.24, () => {
                actor.root.visible = true;
                actor.baseX = homeX(target) - way * .98;
                actor.weapon.trailCount = 0;
                smoke(actor.baseX - way * .3, actor.baseZ - .5, 6, .8);
                lamp(0, skill.color, actor.baseX, 1.3, 9, 1.3);
            });
        } else gather(actor, way, skill, 1.5);

        const beats = [[.3, .2], [.72, .18], [1.12, .2]]; // [lúc ra chiêu, thời gian bay]
        beats.forEach(([at, flight], i) => {
            const beat = i + 1;
            after(at, () => { dash ? actor.animation.play(skill.clips[i]) : launch(actor, target, way, skill, beat, flight); });
            after(at + flight, () => {
                const y = beat === 1 ? 1.2 : .6;
                if (dash || skill.kind === 'waves') slashMark(target.baseX, y, way, skill, [-.5, .7, 0][i], beat === 3 ? 1.5 : .95);
                if (beat < 3) hit(target, way, skill, y, beat === 1 ? 1.5 : 1.8);
                else finish(side, target, way, skill, true);
                if (beat === 1) label(skill.name, target.baseX * .56, 1.62, 1.5, .75);
                if (beat === 2) fallTo(target, 1, .3);
                if (beat === 1 && skill.petals) scatter(target.baseX, 1, target.baseZ, 16, 1.6, shardTones(skill));
            });
        });
        after(1.75, () => {
            fx.dimTo = fx.queue.length ? 1 : 0;
            fallTo(target, 0, .34);
            target.animation.play('Recover');
            if (dash) { smoke(actor.baseX, actor.baseZ, 7, .8); smoke(home, actor.baseZ, 7, .8); actor.baseX = home; actor.weapon.trailCount = 0; actor.animation.play('Idle'); }
        });
        after(2.1, nextStrike);
    }

    function quickStrike(side, actor, target, skill) {
        const fx = state.fx, way = actor.side === 'player' ? 1 : -1;
        fx.dimTo = 1;
        lamp(0, skill.color, actor.baseX, 1.3, 9, .5);
        const quick = skill.kind === 'dash' ? Object.assign({}, skill, { kind: 'waves' }) : skill;
        launch(actor, target, way, quick, 1, .2);
        after(.22, () => {
            slashMark(target.baseX, 1.15, way, skill, -.4, 1.1);
            label(skill.name, target.baseX * .56, 1.62, 1.4, .6);
            target.animation.play('Knockback');
            tween(.35, t => { target.pushed = .3 * Math.sin(Math.PI * t); });
            finish(side, target, way, skill, false);
        });
        after(.72, nextStrike);
    }

    function resetStrikes() {
        const fx = state.fx;
        if (!fx) return;
        fx.tweens.splice(0).forEach(item => { item.step(1); if (item.done) item.done(); });
        fx.tasks.length = fx.queue.length = 0;
        fx.busy = false;
        fx.dimTo = 0;
        fx.flash.style.opacity = 0;
        fx.lamps.forEach(light => { light.intensity = 0; });
        fx.puffs.forEach(puff => { puff.life = Math.min(puff.life, .12); });
        Object.values(state.actors).forEach(actor => {
            restoreColour(actor);
            actor.root.visible = true;
            actor.motion = actor.fallKey = null;
            actor.fall = actor.hop = actor.pushed = 0;
            actor.baseX = homeX(actor);
        });
    }

    // Hạ gục: vòng sóng lớn, nổ sáng, người thua nằm lại
    function knockout(outcome) {
        if (outcome !== 'WIN' && outcome !== 'LOSE') return;
        const loser = actorByName(outcome === 'WIN' ? 'opponent' : 'player');
        const skill = { kind: 'fire', color: 0xff8a2a, light: 0xffe7a8 };
        const x = loser.baseX;
        loser.animation.play('Knockback'); // nằm hẳn xuống thay vì quỳ
        if (reducedMotion) { loser.fall = 1; return; }
        flashWhite(loser, .16);
        burst(x, 1.1, loser.baseZ, skill, 3.4);
        smoke(x, loser.baseZ, 18, 1.8, flame, .3, 1.4);
        groundRing(x, 0xffffff, 6, .9);
        const wavefront = plate(state.fx.tex.ring, 0xffffff);
        wavefront.position.set(x, 1.1, 1);
        wavefront.material.depthTest = false;
        show(wavefront, .8, (o, t) => { o.scale.setScalar(6.5 * ease(t)); o.material.opacity = 1 - t; });
        lamp(1, skill.color, x, 1.2, 16, .8);
        state.fx.punch = { startedAt: performance.now(), x: x * .3, push: .9, length: 1100 };
        fallTo(loser, 1, .6);
    }

    function setDim(amount) {
        const fx = state.fx, stage = state.stage;
        state.renderer.toneMappingExposure = 1.08 - .68 * amount;
        if (!stage) return;
        if (fx.dimStage !== stage) {
            fx.dimStage = stage;
            fx.flats = new Map();
            state.environment.traverse(mesh => [].concat(mesh.material || []).forEach(material => {
                if (material.toneMapped === false && material.color) fx.flats.set(material, material.color.clone());
            }));
        }
        fx.flats.forEach((color, material) => {
            material.color.copy(color).multiplyScalar(1 - .72 * amount);
            material.color.b += color.b * .1 * amount;
        });
        stage.sky.material.uniforms.dim.value = amount;
    }

    // Nạp hình và shader ngay khi vào trận để đòn đầu tiên không bị khựng
    function warmUp() {
        const fx = state.fx, group = new state.THREE.Group();
        fx.warm = true;
        Object.values(fx.tex).concat(Object.values(fx.labels), fx.white.matcap).forEach(map => state.renderer.initTexture(map));
        group.add(plate(fx.tex.glow, 0xffffff), plate(fx.tex.charm, 0xffffff, false),
            new state.THREE.Mesh(fx.crescent, fx.paint({}, false)), new state.THREE.Mesh(fx.square, fx.paint({}, true)),
            new state.THREE.Mesh(fx.spike, new state.THREE.MeshStandardMaterial({ transparent: true, flatShading: true, toneMapped: false, fog: false })));
        state.scene.add(group);
        const actors = Object.values(state.actors), kept = [];
        actors.forEach(actor => actor.root.traverse(mesh => {
            if (mesh.isMesh) { kept.push([mesh, mesh.material]); mesh.material = fx.white; }
        }));
        state.renderer.compile(state.scene, state.camera);
        kept.forEach(([mesh, material]) => { mesh.material = material; });
        state.scene.remove(group);
    }

    // Máy vẽ không kịp thì giảm độ nét của cảnh 3D (chữ và bảng câu hỏi không bị ảnh hưởng)
    function keepSmooth(now) {
        const fx = state.fx, gap = now - (fx.last || now);
        if (gap <= 0 || gap > 120) return; // tab ẩn hoặc vừa quay lại
        fx.pace = (fx.pace || 16) * .96 + gap * .04;
        fx.frames = (fx.frames || 0) + 1;
        const ratio = state.renderer.getPixelRatio();
        if (fx.frames < 50 || fx.pace < 24 || ratio <= .8) return;
        fx.frames = 0;
        fx.pace = 16;
        state.renderer.setPixelRatio(Math.max(.8, ratio * .85));
    }

    function updateStrikeEffects(now) {
        const fx = state.fx;
        if (!fx.warm) warmUp();
        keepSmooth(now);
        const delta = Math.min(.4, (now - (fx.last || now)) / 1000); // theo giờ thật, máy chậm không bị trễ
        fx.last = now;
        fx.tasks.filter(task => task.at <= now).sort((a, b) => a.at - b.at).forEach(task => {
            const index = fx.tasks.indexOf(task);
            if (index < 0) return;
            fx.tasks.splice(index, 1);
            task.run();
        });
        fx.tweens.slice().forEach(item => {
            const t = Math.min(1, (now - item.from) / item.length);
            item.step(t);
            if (t < 1) return;
            const index = fx.tweens.indexOf(item);
            if (index >= 0) fx.tweens.splice(index, 1);
            if (item.done) item.done();
        });
        if (Math.abs(fx.dim - fx.dimTo) > .002 || fx.dimStage !== state.stage) {
            fx.dim += (fx.dimTo - fx.dim) * Math.min(1, delta * 11);
            if (Math.abs(fx.dim - fx.dimTo) <= .002) fx.dim = fx.dimTo;
            setDim(fx.dim);
        }
        Object.values(state.actors).forEach(applyFall);
        fx.puffs.forEach(puff => {
            if (puff.life <= 0) return;
            puff.life -= delta;
            puff.mesh.visible = puff.life > 0;
            const t = 1 - Math.max(0, puff.life) / puff.total, grow = 1 - Math.pow(1 - t, 4);
            const size = puff.size * (.4 + grow * .75) * (1 - t * t * .5);
            puff.mesh.position.set(puff.x + puff.dx * grow, puff.y + puff.dy * grow, puff.z);
            puff.mesh.scale.set(size, size * puff.stretch, size);
            puff.mesh.material.uniforms.alpha.value = .94 * Math.min(1, (1 - t) * 2.6);
        });
        fx.leaves.forEach(leaf => {
            if (leaf.life <= 0) return;
            leaf.life -= delta;
            leaf.mesh.visible = leaf.life > 0;
            leaf.v.multiplyScalar(Math.exp(-1.6 * delta));
            leaf.v.y -= 3.4 * delta;
            leaf.mesh.position.addScaledVector(leaf.v, delta);
            leaf.mesh.rotation.x += leaf.spin.x * delta;
            leaf.mesh.rotation.y += leaf.spin.y * delta;
            leaf.mesh.rotation.z += leaf.spin.z * delta;
        });
        if (fx.punch) {
            const t = (now - fx.punch.startedAt) / fx.punch.length, base = state.cameraBasePosition;
            if (t >= 1) {
                state.camera.position.copy(base);
                fx.punch = null;
            } else {
                const push = t < .14 ? t / .14 : Math.pow(1 - (t - .14) / .86, 2);
                const shake = Math.pow(1 - t, 3) * .09 * fx.punch.push;
                state.camera.position.set(base.x + fx.punch.x * push + Math.sin(now * .09) * shake,
                    base.y + Math.cos(now * .11) * shake * .6, base.z - fx.punch.push * push);
            }
        }
    }

    function createSparks(THREE) {
        const count = 28;
        const positions = new Float32Array(count * 3);
        const geometry = new THREE.BufferGeometry();
        const attribute = new THREE.BufferAttribute(positions, 3);
        attribute.setUsage(THREE.DynamicDrawUsage);
        geometry.setAttribute('position', attribute);
        const material = new THREE.PointsMaterial({
            color: 0xffdf8b, size: .09, transparent: true,
            opacity: 0, depthWrite: false
        });
        return {
            points: new THREE.Points(geometry, material),
            velocities: [],
            origin: new THREE.Vector3(),
            startedAt: 0
        };
    }

    function setSparks(position, color) {
        if (!state.sparks) return;
        const attribute = state.sparks.points.geometry.attributes.position;
        const velocities = [];
        state.sparks.origin.copy(position);
        state.sparks.points.material.color.setHex(color || 0xffdf8b);
        for (let index = 0; index < attribute.count; index++) {
            attribute.setXYZ(index, state.sparks.origin.x, state.sparks.origin.y, state.sparks.origin.z);
            velocities.push([
                (Math.random() - .5) * 3.2,
                Math.random() * 2.8,
                (Math.random() - .5) * 1.3
            ]);
        }
        attribute.needsUpdate = true;
        state.sparks.velocities = velocities;
        state.sparks.startedAt = performance.now();
        state.sparks.points.material.opacity = .95;
    }

    function createWeapon(THREE, model, profile, side, modelId) {
        const socket = model.getObjectByName(profile.weaponSocket);
        const sheathSocket = model.getObjectByName(profile.sheathSocket);
        if (!socket || !sheathSocket) {
            throw new Error('Weapon attachment bones are missing for ' + side + '.');
        }
        const sword = new THREE.Group();
        sword.name = side + '-katana';
        sword.position.set(profile.weaponOffset[0], profile.weaponOffset[1], profile.weaponOffset[2]);
        sword.rotation.set(profile.weaponRotation[0], profile.weaponRotation[1], profile.weaponRotation[2]);

        const countMesh = mesh => {
            mesh.castShadow = true;
            mesh.receiveShadow = true;
            sword.add(mesh);
            return mesh;
        };

        forgeKatana(sword, modelId, countMesh);

        const tip = new THREE.Object3D();
        tip.position.set(0, .012, 1.07);
        sword.add(tip);
        socket.add(sword);

        const trailPoints = new Float32Array(12 * 3);
        const trailVertices = new Float32Array(12 * 2 * 3);
        const trailGeometry = new THREE.BufferGeometry();
        trailGeometry.setAttribute('position', new THREE.BufferAttribute(trailVertices, 3));
        const trailIndices = [];
        for (let index = 0; index < 11; index++) {
            const first = index * 2;
            trailIndices.push(first, first + 1, first + 2, first + 1, first + 3, first + 2);
        }
        trailGeometry.setIndex(trailIndices);
        const trail = new THREE.Mesh(trailGeometry, new THREE.MeshBasicMaterial({
            color: side === 'player' ? 0x9cf2ff : 0xffa28d,
            transparent: true,
            opacity: .72,
            side: THREE.DoubleSide,
            depthWrite: false,
            blending: THREE.AdditiveBlending
        }));
        trail.frustumCulled = false;
        trail.visible = false;
        state.scene.add(trail);

        return {
            attached: sword.parent === socket,
            socketName: socket.name,
            sheathSocketName: sheathSocket.name,
            sword,
            tip,
            trail,
            trailPoints,
            trailVertices,
            trailCount: 0,
            tipPosition: new THREE.Vector3(),
            tangent: new THREE.Vector3(),
            viewDirection: new THREE.Vector3(),
            ribbonSide: new THREE.Vector3(),
            trailCurrent: new THREE.Vector3(),
            setDrawn(visible) {
                sword.visible = visible;
            },
            dispose() {
                socket.remove(sword);
                state.scene.remove(trail);
                sword.traverse(object => {
                    if (!object.isMesh) return;
                    object.geometry.dispose();
                    if (Array.isArray(object.material)) object.material.forEach(material => material.dispose());
                    else object.material.dispose();
                });
                trail.geometry.dispose();
                trail.material.dispose();
            },
            meshCount: 10
        };
    }

    function updateWeaponTrail(actor) {
        const weapon = actor.weapon;
        const active = actor.animation.getStrikePhase() !== null && weapon.sword.visible;
        if (!active) {
            weapon.trail.visible = false;
            weapon.trailCount = 0;
            return;
        }
        weapon.tip.getWorldPosition(weapon.tipPosition);
        for (let index = Math.min(weapon.trailCount, 11); index > 0; index--) {
            const offset = index * 3;
            const previous = offset - 3;
            weapon.trailPoints[offset] = weapon.trailPoints[previous];
            weapon.trailPoints[offset + 1] = weapon.trailPoints[previous + 1];
            weapon.trailPoints[offset + 2] = weapon.trailPoints[previous + 2];
        }
        weapon.trailPoints[0] = weapon.tipPosition.x;
        weapon.trailPoints[1] = weapon.tipPosition.y;
        weapon.trailPoints[2] = weapon.tipPosition.z;
        weapon.trailCount = Math.min(12, weapon.trailCount + 1);
        const cameraPosition = state.camera.position;
        for (let index = 0; index < weapon.trailCount; index++) {
            const offset = index * 3;
            const current = weapon.trailCurrent.set(
                weapon.trailPoints[offset], weapon.trailPoints[offset + 1],
                weapon.trailPoints[offset + 2]);
            const newerOffset = Math.max(0, index - 1) * 3;
            const olderOffset = Math.min(weapon.trailCount - 1, index + 1) * 3;
            weapon.tangent.set(
                weapon.trailPoints[newerOffset] - weapon.trailPoints[olderOffset],
                weapon.trailPoints[newerOffset + 1] - weapon.trailPoints[olderOffset + 1],
                weapon.trailPoints[newerOffset + 2] - weapon.trailPoints[olderOffset + 2]);
            weapon.viewDirection.subVectors(cameraPosition, current);
            weapon.ribbonSide.crossVectors(weapon.tangent, weapon.viewDirection);
            if (weapon.ribbonSide.lengthSq() < .000001) weapon.ribbonSide.set(0, 0, 1);
            weapon.ribbonSide.normalize().multiplyScalar(.055 * (1 - index / 13));
            const vertex = index * 6;
            weapon.trailVertices[vertex] = current.x + weapon.ribbonSide.x;
            weapon.trailVertices[vertex + 1] = current.y + weapon.ribbonSide.y;
            weapon.trailVertices[vertex + 2] = current.z + weapon.ribbonSide.z;
            weapon.trailVertices[vertex + 3] = current.x - weapon.ribbonSide.x;
            weapon.trailVertices[vertex + 4] = current.y - weapon.ribbonSide.y;
            weapon.trailVertices[vertex + 5] = current.z - weapon.ribbonSide.z;
        }
        weapon.trail.geometry.attributes.position.needsUpdate = true;
        weapon.trail.geometry.setDrawRange(0, Math.max(0, (weapon.trailCount - 1) * 6));
        weapon.trail.visible = weapon.trailCount > 1;
    }

    function createActor(side, modelId) {
        const THREE = state.THREE;
        const asset = state.models[modelId];
        const model = asset.scene;
        model.traverse(object => {
            if (object.isBone && object.userData.jepsRestQuaternion) {
                object.quaternion.copy(object.userData.jepsRestQuaternion);
                object.position.copy(object.userData.jepsRestPosition);
            }
        });
        model.scale.setScalar(1);
        model.position.set(0, 0, 0);
        const bounds = new THREE.Box3().setFromObject(model);
        const height = Math.max(.1, bounds.max.y - bounds.min.y);
        const scale = 1.72 / height;
        model.scale.setScalar(scale);
        model.position.y = -bounds.min.y * scale;
        const root = new THREE.Group();
        root.name = side + '-fighter';
        root.position.set(side === 'player' ? -state.spread : state.spread, 0, .55);
        root.rotation.y = side === 'player' ? Math.PI / 2 : -Math.PI / 2;
        root.add(model);
        state.scene.add(root);
        const cloths = dressCharacter(model, modelId);
        const weapon = createWeapon(THREE, model, asset.profile, side, modelId);
        const animation = new CharacterAnimationController(
            THREE, model, asset.animations, asset.profile, weapon, modelId);
        animation.play('Idle');
        return {
            side,
            modelId,
            model,
            root,
            baseX: root.position.x,
            baseZ: root.position.z,
            skinnedMeshes: asset.skinnedMeshes,
            profile: asset.profile,
            weapon,
            cloths,
            motion: null,
            introStartedAt: 0,
            reactionGeneration: 0,
            animation
        };
    }

    function rebuildActors() {
        resetStrikes();
        Object.values(state.actors).forEach(actor => {
            actor.animation.dispose();
            actor.weapon.dispose();
            state.scene.remove(actor.root);
        });
        state.actors = {
            player: createActor('player', state.playerCharacter),
            opponent: createActor('opponent', state.opponentCharacter)
        };
    }

    function beginIntro() {
        if (!state.ready) return;
        const now = performance.now();
        state.introStartedAt = now;
        Object.values(state.actors).forEach(actor => {
            actor.root.position.x = actor.side === 'player' ? -3.8 : 3.8;
            actor.introStartedAt = now;
            actor.weapon.setDrawn(false);
            actor.animation.play('Run');
        });
        scheduleRender();
    }

    function actorByName(name) {
        return state.actors[name === 'opponent' ? 'opponent' : 'player'];
    }

    function normalizeCombatSide(value) {
        const side = String(value || '').toUpperCase();
        if (['PLAYER', 'HUMAN'].includes(side)) return 'PLAYER';
        if (['OPPONENT', 'AI', 'BOT', 'RONIN'].includes(side)) return 'OPPONENT';
        return side === 'BOTH' ? 'BOTH' : 'OPPONENT';
    }

    function resolveActionName(value) {
        const key = normalizeName(value);
        return actionAliases[key] || value;
    }

    function setActorMotion(actor, profile, startedAt) {
        actor.motion = {
            startedAt,
            duration: profile.duration,
            forward: profile.forward || 0,
            lateral: profile.lateral || 0
        };
    }

    function cancelIntro(actor) {
        if (!actor.introStartedAt) return;
        actor.introStartedAt = 0;
        actor.root.position.set(actor.baseX, 0, actor.baseZ);
    }

    function performStrike(side, move) {
        const actor = actorByName(side === 'OPPONENT' ? 'opponent' : 'player');
        const target = actorByName(side === 'OPPONENT' ? 'player' : 'opponent');
        const moveName = resolveActionName(move);
        const key = normalizeName(moveName);
        const profile = strikeProfiles[key];
        if (!profile || !actor.animation.play(moveName)) return;
        cancelIntro(actor);
        actor.motion = null;
        const targetGeneration = ++target.reactionGeneration;
        const startedAt = performance.now();
        const combatSpeed = .78;
        const event = {
            type: 'strike',
            side,
            move: moveName,
            startedAt,
            duration: profile.duration * combatSpeed,
            impactAt: profile.impact * combatSpeed,
            clashAt: profile.clash ? profile.clash * combatSpeed : undefined,
            impactTriggered: false,
            clashTriggered: false,
            targetState: profile.hit,
            targetGeneration
        };
        state.combatEvents.push(event);
        setActorMotion(actor, { duration: profile.duration * combatSpeed, forward: profile.forward }, startedAt);
        if (key === 'counterattack') target.animation.play('SwordBlock');
        scheduleRender();
    }

    function beginClash(side) {
        const attacker = actorByName(side === 'OPPONENT' ? 'opponent' : 'player');
        const target = actorByName(side === 'OPPONENT' ? 'player' : 'opponent');
        cancelIntro(attacker);
        cancelIntro(target);
        attacker.reactionGeneration++;
        target.reactionGeneration++;
        const startedAt = performance.now();
        [attacker, target].forEach(actor => setActorMotion(actor, {
            duration: .78,
            forward: .82,
            lateral: actor.side === 'player' ? .32 : -.32
        }, startedAt));
        attacker.animation.play('Parry');
        target.animation.play('Parry');
        state.combatEvents.push({
            type: 'clash',
            side,
            startedAt,
            duration: .78,
            clashAt: .32,
            clashTriggered: false
        });
        scheduleRender();
    }

    function triggerImpact(event, now) {
        const target = actorByName(event.side === 'OPPONENT' ? 'player' : 'opponent');
        const attacker = actorByName(event.side === 'OPPONENT' ? 'opponent' : 'player');
        if (event.targetGeneration !== target.reactionGeneration) return;
        cancelIntro(target);
        target.motion = null;
        target.root.position.set(target.baseX, 0, target.baseZ);
        if (event.targetState) target.animation.play(event.targetState);
        const position = new state.THREE.Vector3(
            target.root.position.x, 1.18, target.root.position.z);
        const color = event.side === 'OPPONENT' ? 0xffa28d : 0x9cf2ff;
        setSparks(position, event.targetState === 'Knockback' ? 0xffd173 : color);
        state.slash.position.copy(position);
        state.slash.scale.setScalar(event.move === 'HeavySlash' ? .92 : .66);
        state.slash.material.color.setHex(color);
        state.slash.material.opacity = .94;
        state.slash.visible = true;
        state.impactEffect = { startedAt: now, duration: .32 };
        if (event.move === 'HeavySlash' || event.move === 'SpecialAttack'
                || event.move === 'CounterAttack') {
            state.cameraShake = { startedAt: now, duration: .18, strength: .025 };
        }
        attacker.weapon.trail.material.opacity = .9;
        strikeImpact(event, target, now);
    }

    function triggerWeaponClash(event, now) {
        const attacker = actorByName(event.side === 'OPPONENT' ? 'opponent' : 'player');
        const defender = actorByName(event.side === 'OPPONENT' ? 'player' : 'opponent');
        const first = attacker.weapon.tip.getWorldPosition(attacker.weapon.tipPosition);
        const second = defender.weapon.tip.getWorldPosition(defender.weapon.tipPosition);
        const position = first.clone().lerp(second, .5);
        setSparks(position, 0xffe6a1);
        state.slash.position.copy(position);
        state.slash.scale.setScalar(.42);
        state.slash.material.color.setHex(0xffefb0);
        state.slash.material.opacity = 1;
        state.slash.visible = true;
        state.impactEffect = { startedAt: now, duration: .24 };
        state.cameraShake = { startedAt: now, duration: .16, strength: .016 };
    }

    function startSequence(sequence, side) {
        const action = resolveActionName(sequence);
        const key = normalizeName(action);
        const sides = side === 'BOTH' ? ['PLAYER', 'OPPONENT'] : [side];
        if (strikeProfiles[key]) {
            sides.forEach(attacker => beginStrike(attacker, action));
            return;
        }
        if (key === 'parry') {
            beginClash(side === 'BOTH' ? 'PLAYER' : side);
            return;
        }
        const movement = {
            dodgeleft: { duration: .68, lateral: -.3 },
            dodgeright: { duration: .68, lateral: .3 },
            backstep: { duration: .62, forward: -.28 }
        }[key];
        sides.forEach(attacker => {
            const actor = actorByName(attacker === 'OPPONENT' ? 'opponent' : 'player');
            cancelIntro(actor);
            if (actor.animation.play(action)) {
                actor.reactionGeneration++;
                if (movement) setActorMotion(actor, movement, performance.now());
            }
        });
        scheduleRender();
    }

    function handleEvent(event) {
        if (event.type === 'attack') {
            const move = event.move || attackMoves[state.attackSequenceIndex++ % attackMoves.length];
            if (event.side === 'BOTH') {
                beginStrike('PLAYER', move);
                beginStrike('OPPONENT', move);
            } else {
                beginStrike(event.side, move);
            }
        } else if (event.type === 'sequence') {
            startSequence(event.sequence, normalizeCombatSide(event.side));
        } else if (event.type === 'animation') {
            const actor = actorByName(event.actor);
            if (actor) {
                cancelIntro(actor);
                if (actor.animation.play(resolveActionName(event.animation))) {
                    actor.reactionGeneration++;
                }
            }
            scheduleRender();
        } else if (event.type === 'result') {
            resetStrikes();
            Object.values(state.actors).forEach(cancelIntro);
            Object.values(state.actors).forEach(actor => actor.reactionGeneration++);
            if (event.outcome === 'WIN') {
                state.actors.player.animation.play('VictoryPose');
                state.actors.opponent.animation.play('DefeatPose');
            } else if (event.outcome === 'LOSE') {
                state.actors.player.animation.play('DefeatPose');
                state.actors.opponent.animation.play('VictoryPose');
            } else {
                state.actors.player.animation.play('SwordBlock');
                state.actors.opponent.animation.play('SwordBlock');
            }
            state.combatEvents.length = 0;
            knockout(event.outcome);
            scheduleRender();
        }
    }

    function updateEffects(time, now, delta) {
        if (state.petals) {
            const attribute = state.petals.points.geometry.attributes.position;
            state.petals.velocities.forEach((velocity, index) => {
                let x = attribute.getX(index) + velocity[0] * delta + Math.sin(time + velocity[3]) * .002;
                let y = attribute.getY(index) - velocity[1] * delta;
                let z = attribute.getZ(index) + velocity[2] * delta;
                if (y < -.1) {
                    x = (Math.random() - .5) * 14;
                    y = 4.5 + Math.random() * 2.5;
                    z = (Math.random() - .5) * 12 - 2;
                }
                attribute.setXYZ(index, x, y, z);
            });
            attribute.needsUpdate = true;
        }
        state.flags.forEach(flag => {
            const attribute = flag.geometry.attributes.position;
            const base = flag.userData.basePositions;
            for (let index = 0; index < attribute.count; index++) {
                const x = base[index * 3];
                const y = base[index * 3 + 1];
                const wave = reducedMotion ? 0 : Math.sin(time * 2.2 + x * 3 + y * 4) * .07;
                attribute.setZ(index, base[index * 3 + 2] + wave);
            }
            attribute.needsUpdate = true;
        });
        if (state.sparks && state.sparks.startedAt) {
            const elapsed = (now - state.sparks.startedAt) / 1000;
            const attribute = state.sparks.points.geometry.attributes.position;
            state.sparks.velocities.forEach((velocity, index) => {
                attribute.setXYZ(index,
                    state.sparks.origin.x + velocity[0] * elapsed,
                    state.sparks.origin.y + velocity[1] * elapsed - 2.3 * elapsed * elapsed,
                    state.sparks.origin.z + velocity[2] * elapsed);
            });
            attribute.needsUpdate = true;
            state.sparks.points.material.opacity = Math.max(0, 1 - elapsed * 2.4);
        }
        if (state.impactEffect) {
            const elapsed = (now - state.impactEffect.startedAt) / (state.impactEffect.duration * 1000);
            state.slash.scale.multiplyScalar(1 + delta * 1.7);
            state.slash.material.opacity = Math.max(0, .94 * (1 - elapsed));
            if (elapsed >= 1) {
                state.slash.visible = false;
                state.impactEffect = null;
            }
        }
        if (state.cameraShake) {
            const elapsed = (now - state.cameraShake.startedAt) / (state.cameraShake.duration * 1000);
            if (elapsed >= 1) {
                state.camera.position.copy(state.cameraBasePosition);
                state.cameraShake = null;
            } else {
                const falloff = 1 - elapsed;
                const amount = state.cameraShake.strength * falloff;
                state.camera.position.copy(state.cameraBasePosition);
                state.camera.position.x += Math.sin(now * .075) * amount;
                state.camera.position.y += Math.cos(now * .092) * amount * .45;
            }
        }
    }

    function updateActors(now, delta) {
        Object.values(state.actors).forEach(actor => {
            if (actor.introStartedAt) {
                const progress = Math.min(1, (now - actor.introStartedAt) / 880);
                const eased = 1 - Math.pow(1 - progress, 3);
                actor.root.position.x = actor.side === 'player'
                    ? -3.8 + (3.8 - state.spread) * eased
                    : 3.8 - (3.8 - state.spread) * eased;
                if (progress >= 1) {
                    actor.introStartedAt = 0;
                    actor.root.position.x = actor.baseX;
                    actor.animation.play('DrawWeapon');
                }
            } else if (actor.motion) {
                const progress = Math.min(1, (now - actor.motion.startedAt) / (actor.motion.duration * 1000));
                const amount = Math.sin(progress * Math.PI);
                const facing = actor.side === 'player' ? 1 : -1;
                actor.root.position.x = actor.baseX + facing * actor.motion.forward * amount;
                actor.root.position.z = actor.baseZ + actor.motion.lateral * amount;
                if (progress >= 1) actor.motion = null;
            } else {
                actor.root.position.x = actor.baseX;
                actor.root.position.z = actor.baseZ;
            }
            actor.animation.update(delta);
            if (!reducedMotion) actor.cloths.forEach(update => update(now / 1000 + (actor.side === 'player' ? 0 : 2)));
            updateWeaponTrail(actor);
        });
        updateCombatEvents(now);
    }

    function updateCombatEvents(now) {
        for (let index = state.combatEvents.length - 1; index >= 0; index--) {
            const event = state.combatEvents[index];
            const elapsed = (now - event.startedAt) / 1000;
            if (event.clashAt !== undefined && !event.clashTriggered && elapsed >= event.clashAt) {
                event.clashTriggered = true;
                triggerWeaponClash(event, now);
            }
            if (event.type === 'strike' && !event.impactTriggered && elapsed >= event.impactAt) {
                event.impactTriggered = true;
                triggerImpact(event, now);
            }
            if (elapsed >= event.duration) state.combatEvents.splice(index, 1);
        }
    }

    function render() {
        state.animationFrame = 0;
        if (!state.ready || state.disposed || document.hidden || !state.visible) return;
        const now = performance.now();
        const delta = Math.min(state.clock.getDelta(), .05);
        const time = now / 1000;
        updateActors(now, now < state.fx.freezeUntil ? delta * .05 : delta);
        updateEffects(time, now, delta);
        updateStrikeEffects(now, delta);
        state.renderer.render(state.scene, state.camera);
        scheduleRender();
    }

    function scheduleRender() {
        if (!state.animationFrame && state.ready && !state.disposed
                && !document.hidden && state.visible) {
            state.animationFrame = requestAnimationFrame(render);
        }
    }

    window.addEventListener('pagehide', api.dispose, { once: true });
})();
