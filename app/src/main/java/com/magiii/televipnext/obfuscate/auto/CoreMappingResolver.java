package com.magiii.televipnext.obfuscate.auto;

import com.magiii.televipnext.Class.ClassNames;
import com.magiii.televipnext.Clients.ClientManager;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Orchestrates core BaseController, Messenger, FileLoader, and SendMessagesHelper mappings and delegates domain resolution.
 */
final class CoreMappingResolver {

    private CoreMappingResolver() {}

    static void resolveAll(MappingContext ctx, DexScanner scanner, ClassLoader classLoader) {
        // 1. Reflection-based superclasses (immune to R8), with DEX fallback
        String baseControllerDesc = MappingContext.getSuperDesc(classLoader, ClassNames.CONNECTIONS_MANAGER);
        if (baseControllerDesc == null) {
            baseControllerDesc = scanner.getSuperClass(DexScanner.javaToDesc(ClassNames.CONNECTIONS_MANAGER));
        }
        String applicationLoaderDesc = null;
        if (MappingContext.hasClass(scanner, "Lorg/telegram/messenger/ApplicationLoader;")
                && MappingContext.hasStaticFieldOfType(scanner, "Lorg/telegram/messenger/ApplicationLoader;", "Landroid/content/Context;")) {
            applicationLoaderDesc = "Lorg/telegram/messenger/ApplicationLoader;";
        }
        if (applicationLoaderDesc == null) {
            String cur = scanner.getSuperClass("Lorg/telegram/messenger/ApplicationLoaderImpl;");
            if (cur == null) {
                cur = MappingContext.getSuperDesc(classLoader, "org.telegram.messenger.ApplicationLoaderImpl");
            }
            for (int hop = 0; hop < 4 && cur != null && !"Landroid/app/Application;".equals(cur); hop++) {
                if (MappingContext.hasStaticFieldOfType(scanner, cur, "Landroid/content/Context;")) {
                    applicationLoaderDesc = cur;
                    break;
                }
                cur = scanner.getSuperClass(cur);
            }
            if (applicationLoaderDesc == null) {
                applicationLoaderDesc = MappingContext.getSuperDesc(classLoader, "org.telegram.messenger.ApplicationLoaderImpl");
                if (applicationLoaderDesc == null) {
                    applicationLoaderDesc = scanner.getSuperClass("Lorg/telegram/messenger/ApplicationLoaderImpl;");
                }
                if (applicationLoaderDesc == null && MappingContext.hasClass(scanner, "Lorg/telegram/messenger/ApplicationLoader;")) {
                    applicationLoaderDesc = "Lorg/telegram/messenger/ApplicationLoader;";
                }
            }
        }
        String baseFragmentDesc = MappingContext.getSuperDesc(classLoader, ClassNames.PROFILE_ACTIVITY);
        if (baseFragmentDesc == null) {
            baseFragmentDesc = scanner.getSuperClass(DexScanner.javaToDesc(ClassNames.PROFILE_ACTIVITY));
        }
        if (baseFragmentDesc != null) {
            String cur = baseFragmentDesc;
            for (int hop = 0; hop < 6; hop++) {
                String sup = scanner.getSuperClass(cur);
                if (sup == null && classLoader != null) {
                    sup = MappingContext.getSuperDesc(classLoader, DexScanner.descToJava(cur));
                }
                if (sup == null || "Ljava/lang/Object;".equals(sup)) {
                    break;
                }
                cur = sup;
            }
            baseFragmentDesc = cur;
        }

        if (applicationLoaderDesc != null) {
            ctx.addClass(ClassNames.APPLICATION_LOADER, applicationLoaderDesc);
            String appCtxField = MappingContext.hasFieldNamed(scanner, applicationLoaderDesc, "applicationContext")
                    ? "applicationContext"
                    : scanner.findSingleField(applicationLoaderDesc, true, "Landroid/content/Context;");
            if (appCtxField == null) {
                for (DexScanner.FieldInfo wf : scanner.getWrittenStaticFieldsInMethod(
                        applicationLoaderDesc, "onCreate", new String[0], applicationLoaderDesc)) {
                    if ("Landroid/content/Context;".equals(wf.typeDesc)) {
                        appCtxField = wf.name;
                        break;
                    }
                }
            }
            if (appCtxField == null) {
                for (DexScanner.FieldInfo f : scanner.getFields(applicationLoaderDesc)) {
                    if (f.isStatic && "Landroid/content/Context;".equals(f.typeDesc)) {
                        appCtxField = f.name;
                        break;
                    }
                }
            }
            ctx.addField("ApplicationLoader", "applicationContext", appCtxField);
        }

        String launchActDesc = DexScanner.javaToDesc(ClassNames.LAUNCH_ACTIVITY);
        String launchFrameField = scanner.findSingleField(launchActDesc, false, "Landroid/widget/FrameLayout;");
        if (launchFrameField == null) {
            for (DexScanner.FieldInfo f : scanner.getFields(launchActDesc)) {
                if (!f.isStatic && "frameLayout".equals(f.name) && "Landroid/widget/FrameLayout;".equals(f.typeDesc)) {
                    launchFrameField = f.name;
                    break;
                }
            }
        }
        ctx.addField("LaunchActivity", "frameLayout", launchFrameField);

        String actionBarDesc = null;
        if (baseFragmentDesc != null) {
            ctx.addClass("org.telegram.ui.ActionBar.BaseFragment", baseFragmentDesc);

            // LaunchActivity#presentFragment3: (BaseFragment, Z, Z) -> Z
            String presentFrag3 = scanner.findSingleMethod(launchActDesc, false, "Z", baseFragmentDesc, "Z", "Z");
            ctx.addMethod("LaunchActivity", "presentFragment3", presentFrag3);

            // BaseFragment#getFragmentView: () -> View
            String getFragView = null;
            for (DexScanner.MethodInfo m : scanner.getMethods(baseFragmentDesc)) {
                if (!m.isStatic && "getFragmentView".equals(m.name)
                        && "Landroid/view/View;".equals(m.returnDesc) && m.paramDescs.length == 0) {
                    getFragView = m.name;
                    break;
                }
            }
            if (getFragView == null) {
                getFragView = scanner.findSingleMethod(baseFragmentDesc, false, "Landroid/view/View;");
            }
            ctx.addMethod("BaseFragment", "getFragmentView", getFragView);

            // BaseFragment#fragmentView: raw field or View field read by getFragmentView
            String fragViewField = MappingContext.hasFieldNamed(scanner, baseFragmentDesc, "fragmentView")
                    ? "fragmentView" : null;
            if (fragViewField == null && getFragView != null) {
                for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                        baseFragmentDesc, getFragView, new String[0], baseFragmentDesc)) {
                    if ("Landroid/view/View;".equals(rf.typeDesc)) {
                        fragViewField = rf.name;
                        break;
                    }
                }
            }
            if (fragViewField != null) {
                ctx.addField("BaseFragment", "fragmentView", fragViewField);
            }

            // BaseFragment#presentFragment: (BaseFragment) -> Z
            String bfPresentFrag = null;
            DexScanner.MethodInfo smallestBfPresent = null;
            for (DexScanner.MethodInfo m : scanner.getMethods(baseFragmentDesc)) {
                if (m.isStatic || m.name.startsWith("<") || m.name.startsWith("lambda$")) continue;
                if ("Z".equals(m.returnDesc) && m.paramDescs.length == 1
                        && baseFragmentDesc.equals(m.paramDescs[0])) {
                    if ("presentFragment".equals(m.name)) {
                        bfPresentFrag = m.name;
                        break;
                    }
                    if (m.getInsnsSize() > 0 && (smallestBfPresent == null || m.getInsnsSize() < smallestBfPresent.getInsnsSize())) {
                        smallestBfPresent = m;
                    }
                }
            }
            if (bfPresentFrag == null && smallestBfPresent != null) {
                bfPresentFrag = smallestBfPresent.name;
            }
            ctx.addMethod("BaseFragment", "presentFragment", bfPresentFrag);

            // BaseFragment#createView: (Context) -> android.view.View (smallest vs performCreateView)
            String bfCreateView = MappingContext.hasMethodNamed(scanner, baseFragmentDesc, "createView")
                    ? "createView" : null;
            if (bfCreateView == null) {
                int minCreateInsns = Integer.MAX_VALUE;
                for (DexScanner.MethodInfo m : scanner.getMethods(baseFragmentDesc)) {
                    if (!m.isStatic && m.paramDescs.length == 1
                            && "Landroid/content/Context;".equals(m.paramDescs[0])
                            && "Landroid/view/View;".equals(m.returnDesc)) {
                        int sz = m.getInsnsSize();
                        if (sz > 0 && sz < minCreateInsns) {
                            minCreateInsns = sz;
                            bfCreateView = m.name;
                        }
                    }
                }
            }
            ctx.addMethod("BaseFragment", "createView", bfCreateView);

            // BaseFragment#finishFragment ()V and finishFragment(Z)Z
            String finish0 = MappingContext.hasZeroArgMethodNamed(scanner, baseFragmentDesc, "finishFragment")
                    ? "finishFragment" : null;
            String finish1 = null;
            for (DexScanner.MethodInfo m : scanner.getMethods(baseFragmentDesc)) {
                if (!m.isStatic && "finishFragment".equals(m.name) && m.paramDescs.length == 1
                        && "Z".equals(m.paramDescs[0]) && "Z".equals(m.returnDesc)) {
                    finish1 = m.name;
                    break;
                }
            }
            if (finish0 == null || finish1 == null) {
                for (DexScanner.MethodInfo m : scanner.getMethods(baseFragmentDesc)) {
                    if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 0
                            && m.getInsnsSize() >= 10 && m.getInsnsSize() <= 40) {
                        for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                                baseFragmentDesc, m.name, new String[0], baseFragmentDesc)) {
                            if (ref.paramDescs.length == 1 && "Z".equals(ref.paramDescs[0]) && "Z".equals(ref.returnDesc)) {
                                boolean writesBool = false;
                                for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(
                                        baseFragmentDesc, ref.name, ref.paramDescs, baseFragmentDesc)) {
                                    if ("Z".equals(wf.typeDesc)) {
                                        writesBool = true;
                                        break;
                                    }
                                }
                                if (writesBool) {
                                    if (finish0 == null) finish0 = m.name;
                                    if (finish1 == null) finish1 = ref.name;
                                    break;
                                }
                            }
                        }
                        if (finish0 != null && finish1 != null) break;
                    }
                }
            }
            if (finish0 != null) ctx.addMethod("BaseFragment", "finishFragment", finish0);
            if (finish1 != null) ctx.addMethod("BaseFragment", "finishFragmentBool", finish1);

            // BaseFragment#onBackPressed(Z)Z
            String bfOnBack = null;
            for (DexScanner.MethodInfo m : scanner.getMethods(baseFragmentDesc)) {
                if (!m.isStatic && "onBackPressed".equals(m.name) && m.paramDescs.length == 1
                        && "Z".equals(m.paramDescs[0]) && "Z".equals(m.returnDesc)) {
                    bfOnBack = m.name;
                    break;
                }
            }
            if (bfOnBack == null) {
                for (DexScanner.MethodInfo m : scanner.getMethods(baseFragmentDesc)) {
                    if (!m.isStatic && m.paramDescs.length == 1 && "Z".equals(m.paramDescs[0])
                            && "Z".equals(m.returnDesc) && !m.name.equals(finish1)) {
                        boolean callsZeroZ = false;
                        boolean callsZeroV = false;
                        for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                                baseFragmentDesc, m.name, m.paramDescs, baseFragmentDesc)) {
                            if (ref.paramDescs.length == 0 && "Z".equals(ref.returnDesc)) callsZeroZ = true;
                            if (ref.paramDescs.length == 0 && "V".equals(ref.returnDesc)) callsZeroV = true;
                        }
                        if (callsZeroZ && callsZeroV) {
                            bfOnBack = m.name;
                            break;
                        }
                    }
                }
            }
            if (bfOnBack != null) ctx.addMethod("BaseFragment", "onBackPressed", bfOnBack);

            // BaseFragment#onFragmentDestroy()V
            String bfDestroy = MappingContext.hasZeroArgMethodNamed(scanner, baseFragmentDesc, "onFragmentDestroy")
                    ? "onFragmentDestroy" : null;
            if (bfDestroy == null) {
                int bestDestroyInsns = 0;
                for (DexScanner.MethodInfo m : scanner.getMethods(baseFragmentDesc)) {
                    if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 0 && m.getInsnsSize() >= 90) {
                        boolean writesBool = false;
                        boolean writesDialog = false;
                        for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(
                                baseFragmentDesc, m.name, new String[0], baseFragmentDesc)) {
                            if ("Z".equals(wf.typeDesc)) writesBool = true;
                            if ("Landroid/app/Dialog;".equals(wf.typeDesc)) writesDialog = true;
                        }
                        if (writesBool && !writesDialog && m.getInsnsSize() > bestDestroyInsns) {
                            bestDestroyInsns = m.getInsnsSize();
                            bfDestroy = m.name;
                        }
                    }
                }
            }
            if (bfDestroy != null) ctx.addMethod("BaseFragment", "onFragmentDestroy", bfDestroy);

            // BaseFragment#isSwipeBackEnabled: (MotionEvent) -> Z
            String bfSwipeBack = scanner.findSingleMethod(baseFragmentDesc, false, "Z", "Landroid/view/MotionEvent;");
            if (bfSwipeBack != null) {
                ctx.addMethod("BaseFragment", "isSwipeBackEnabled", bfSwipeBack);
            }

            // BaseFragment#isSupportEdgeToEdge()Z and drawEdgeNavigationBar()Z
            String bfSupportEdgeToEdge = MappingContext.hasZeroArgMethodNamed(
                    scanner, baseFragmentDesc, "isSupportEdgeToEdge") ? "isSupportEdgeToEdge" : null;
            String bfDrawEdgeNavBar = MappingContext.hasZeroArgMethodNamed(
                    scanner, baseFragmentDesc, "drawEdgeNavigationBar") ? "drawEdgeNavigationBar" : null;
            if (bfSupportEdgeToEdge == null || bfDrawEdgeNavBar == null) {
                Map<String, DexScanner.MethodInfo> zeroZMethods = new HashMap<>();
                for (DexScanner.MethodInfo m : scanner.getMethods(baseFragmentDesc)) {
                    if (!m.isStatic && m.paramDescs.length == 0 && "Z".equals(m.returnDesc)) {
                        zeroZMethods.put(m.name, m);
                    }
                }
                for (DexScanner.MethodInfo m : zeroZMethods.values()) {
                    if (m.getInsnsSize() >= 4 && m.getInsnsSize() <= 8) {
                        List<DexScanner.MethodRef> allCalls = scanner.getCalledMethodsInMethod(
                                baseFragmentDesc, m.name, m.paramDescs, null);
                        if (allCalls.size() == 1) {
                            DexScanner.MethodRef ref = allCalls.get(0);
                            DexScanner.MethodInfo target = zeroZMethods.get(ref.name);
                            if (target != null && ref.paramDescs.length == 0 && "Z".equals(ref.returnDesc)
                                    && !target.name.equals(m.name)
                                    && target.getInsnsSize() >= 2 && target.getInsnsSize() <= 4) {
                                if (bfDrawEdgeNavBar == null) bfDrawEdgeNavBar = m.name;
                                if (bfSupportEdgeToEdge == null) bfSupportEdgeToEdge = target.name;
                                break;
                            }
                        }
                    }
                }
            }
            if (bfSupportEdgeToEdge != null) {
                ctx.addMethod("BaseFragment", "isSupportEdgeToEdge", bfSupportEdgeToEdge);
            }
            if (bfDrawEdgeNavBar != null) {
                ctx.addMethod("BaseFragment", "drawEdgeNavigationBar", bfDrawEdgeNavBar);
            }

            // BaseFragment#onResume / DialogsActivity#onResume
            if (MappingContext.hasZeroArgMethodNamed(scanner, baseFragmentDesc, "onResume")) {
                ctx.addMethod("BaseFragment", "onResume", "onResume");
                ctx.addMethod("DialogsActivity", "onResume", "onResume");
                ctx.addMethod("MainTabsActivity", "onResume", "onResume");
            } else {
                Set<String> dialogWrittenZ = new HashSet<>();
                for (DexScanner.MethodInfo m : scanner.getMethods(baseFragmentDesc)) {
                    if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 0) {
                        boolean writesDlg = false;
                        for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(
                                baseFragmentDesc, m.name, new String[0], baseFragmentDesc)) {
                            if ("Landroid/app/Dialog;".equals(wf.typeDesc)) {
                                writesDlg = true;
                                break;
                            }
                        }
                        if (writesDlg) {
                            for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(
                                    baseFragmentDesc, m.name, new String[0], baseFragmentDesc)) {
                                if ("Z".equals(wf.typeDesc)) dialogWrittenZ.add(wf.name);
                            }
                        }
                    }
                }
                for (DexScanner.MethodInfo m : scanner.getMethods(baseFragmentDesc)) {
                    if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 0) {
                        boolean writesDlg = false;
                        boolean writesSameZ = false;
                        for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(
                                baseFragmentDesc, m.name, new String[0], baseFragmentDesc)) {
                            if ("Landroid/app/Dialog;".equals(wf.typeDesc)) writesDlg = true;
                            if ("Z".equals(wf.typeDesc) && dialogWrittenZ.contains(wf.name)) writesSameZ = true;
                        }
                        if (writesSameZ && !writesDlg) {
                            ctx.addMethod("BaseFragment", "onResume", m.name);
                            ctx.addMethod("DialogsActivity", "onResume", m.name);
                            ctx.addMethod("MainTabsActivity", "onResume", m.name);
                            break;
                        }
                    }
                }
            }

            // Resolve ActionBar via BaseFragment method (Context) -> ActionBar (largest ActionBar/ non-SimpleActionBar return type)
            String bestActionBar = null;
            String bestActionBarMeth = null;
            int bestAbMethods = 0;
            for (DexScanner.MethodInfo m : scanner.getMethods(baseFragmentDesc)) {
                if (!m.isStatic && m.paramDescs.length == 1 && "Landroid/content/Context;".equals(m.paramDescs[0])
                        && m.returnDesc.startsWith("Lorg/telegram/ui/ActionBar/")) {
                    int mCnt = scanner.getMethods(m.returnDesc).size();
                    if (mCnt > bestAbMethods) {
                        bestAbMethods = mCnt;
                        bestActionBar = m.returnDesc;
                        bestActionBarMeth = m.name;
                    }
                }
            }
            if (bestActionBar == null) {
                for (DexScanner.MethodInfo m : scanner.getMethods(baseFragmentDesc)) {
                    if (!m.isStatic && m.paramDescs.length == 1 && "Landroid/content/Context;".equals(m.paramDescs[0])
                            && m.returnDesc.startsWith("L")
                            && !m.returnDesc.startsWith("Landroid/") && !m.returnDesc.startsWith("Ljava/")
                            && scanner.isSubclassOf(m.returnDesc, "Landroid/widget/FrameLayout;")) {
                        int mCnt = scanner.getMethods(m.returnDesc).size();
                        if (mCnt >= 30 && mCnt > bestAbMethods) {
                            bestAbMethods = mCnt;
                            bestActionBar = m.returnDesc;
                            bestActionBarMeth = m.name;
                        }
                    }
                }
            }
            if (bestActionBar != null) {
                actionBarDesc = bestActionBar;
                ctx.addClass("org.telegram.ui.ActionBar.ActionBar", bestActionBar);
                if (MappingContext.hasMethodNamed(scanner, baseFragmentDesc, "createActionBar")) {
                    ctx.addMethod("BaseFragment", "createActionBar", "createActionBar");
                } else if (bestActionBarMeth != null) {
                    ctx.addMethod("BaseFragment", "createActionBar", bestActionBarMeth);
                }
                String abField = MappingContext.hasFieldNamed(scanner, baseFragmentDesc, "actionBar")
                        ? "actionBar"
                        : scanner.findSingleField(baseFragmentDesc, false, bestActionBar);
                if (abField != null) {
                    ctx.addField("BaseFragment", "actionBar", abField);
                }
            }
        }

        // 2. PhotoViewer -> MessageObject, ChatActivity, PhotoViewerProvider
        String photoViewerDesc = DexScanner.javaToDesc(ClassNames.PHOTO_VIEWER);
        String msgObjDesc = null;
        String chatActDesc = null;
        String pvProviderDesc = null;

        String chatOpenPhoto = null;
        for (int pass = 0; pass < 2 && msgObjDesc == null; pass++) {
            for (DexScanner.MethodInfo m : scanner.getMethods(photoViewerDesc)) {
                if (!m.isStatic && "Z".equals(m.returnDesc) && m.paramDescs.length == 6
                        && "J".equals(m.paramDescs[2]) && "J".equals(m.paramDescs[3]) && "J".equals(m.paramDescs[4])
                        && (pass == 0
                                ? m.paramDescs[0].startsWith("Lorg/telegram/messenger/")
                                : (m.paramDescs[0].startsWith("L") && !m.paramDescs[0].startsWith("Ljava/") && !m.paramDescs[0].startsWith("Landroid/")))
                        && (pass == 0
                                ? m.paramDescs[1].startsWith("Lorg/telegram/ui/")
                                : (baseFragmentDesc != null
                                        ? scanner.isSubclassOf(m.paramDescs[1], baseFragmentDesc)
                                        : (m.paramDescs[1].startsWith("L") && !m.paramDescs[1].startsWith("Ljava/") && !m.paramDescs[1].startsWith("Landroid/"))))
                        && m.paramDescs[5].startsWith("L")
                        && !m.paramDescs[5].startsWith("Ljava/")
                        && !m.paramDescs[5].startsWith("Landroid/")) {
                    msgObjDesc = m.paramDescs[0];
                    chatActDesc = m.paramDescs[1];
                    pvProviderDesc = m.paramDescs[5];
                    chatOpenPhoto = m.name;
                    break;
                }
            }
        }
        // Prefer exact 6-arg overload used by virtuals/ui/PhotoViewer: (MessageObject, J, J, J, PhotoViewerProvider, Z)
        String callerOpenPhoto = null;
        if (msgObjDesc != null && pvProviderDesc != null) {
            callerOpenPhoto = scanner.findSingleMethod(photoViewerDesc, false, "Z",
                    msgObjDesc, "J", "J", "J", pvProviderDesc, "Z");
        }
        if (callerOpenPhoto != null) {
            ctx.addMethod("PhotoViewer", "openPhoto", callerOpenPhoto);
        } else if (chatOpenPhoto != null) {
            ctx.addMethod("PhotoViewer", "openPhoto", chatOpenPhoto);
        }
        // PhotoViewer#getInstance: largest static () -> PhotoViewer
        DexScanner.MethodInfo bestPvInst = null;
        for (DexScanner.MethodInfo m : scanner.getMethods(photoViewerDesc)) {
            if (m.isStatic && photoViewerDesc.equals(m.returnDesc) && m.paramDescs.length == 0) {
                if (bestPvInst == null || m.getInsnsSize() > bestPvInst.getInsnsSize()) {
                    bestPvInst = m;
                }
            }
        }
        if (bestPvInst != null) {
            ctx.addMethod("PhotoViewer", "getInstance", bestPvInst.name);
        }

        // PhotoViewer#setParentActivity: prefer 1-arg (Activity) -> V, else largest (Activity, ...) -> V
        String setParentExact = scanner.findSingleMethod(photoViewerDesc, false, "V", "Landroid/app/Activity;");
        if (setParentExact != null) {
            ctx.addMethod("PhotoViewer", "setParentActivity", setParentExact);
        } else {
            DexScanner.MethodInfo bestSetParent = null;
            for (DexScanner.MethodInfo m : scanner.getMethods(photoViewerDesc)) {
                if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length >= 1 && m.paramDescs.length <= 3
                        && "Landroid/app/Activity;".equals(m.paramDescs[0])) {
                    if (bestSetParent == null || m.getInsnsSize() > bestSetParent.getInsnsSize()) {
                        bestSetParent = m;
                    }
                }
            }
            if (bestSetParent != null) {
                ctx.addMethod("PhotoViewer", "setParentActivity", bestSetParent.name);
            }
        }

        // PhotoViewer#setIsAboutToSwitchToIndex: larger (I, Z, Z, Z) -> V or R8-reordered (Z, Z, Z, I) -> V
        DexScanner.MethodInfo bestSwitchIdx = null;
        DexScanner.MethodInfo smallSwitchIdx = null;
        for (DexScanner.MethodInfo m : scanner.getMethods(photoViewerDesc)) {
            boolean matchesSig = !m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 4
                    && (("I".equals(m.paramDescs[0]) && "Z".equals(m.paramDescs[1])
                            && "Z".equals(m.paramDescs[2]) && "Z".equals(m.paramDescs[3]))
                        || ("Z".equals(m.paramDescs[0]) && "Z".equals(m.paramDescs[1])
                            && "Z".equals(m.paramDescs[2]) && "I".equals(m.paramDescs[3])));
            if (matchesSig) {
                if (bestSwitchIdx == null || m.getInsnsSize() > bestSwitchIdx.getInsnsSize()) {
                    bestSwitchIdx = m;
                }
                if (smallSwitchIdx == null || m.getInsnsSize() < smallSwitchIdx.getInsnsSize()) {
                    smallSwitchIdx = m;
                }
            }
        }
        if (bestSwitchIdx != null) {
            ctx.addMethod("PhotoViewer", "setIsAboutToSwitchToIndex", bestSwitchIdx.name);
            if (smallSwitchIdx != null && !smallSwitchIdx.name.equals(bestSwitchIdx.name)) {
                Set<String> smallSubItems = new HashSet<>();
                for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(photoViewerDesc, smallSwitchIdx.name, smallSwitchIdx.paramDescs, photoViewerDesc)) {
                    if (rf.typeDesc.startsWith("Lorg/telegram/ui/ActionBar/")
                            || (rf.typeDesc.startsWith("L") && !rf.typeDesc.startsWith("Ljava/")
                            && !rf.typeDesc.startsWith("Landroid/") && !rf.typeDesc.startsWith("["))) {
                        int mCnt = scanner.getMethods(rf.typeDesc).size();
                        if (mCnt >= 20 && mCnt <= 70) {
                            smallSubItems.add(rf.name);
                        }
                    }
                }
                String galleryField = null;
                for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(photoViewerDesc, bestSwitchIdx.name, bestSwitchIdx.paramDescs, photoViewerDesc)) {
                    if (smallSubItems.contains(rf.name)) {
                        galleryField = rf.name;
                        break;
                    }
                }
                if (galleryField != null) {
                    ctx.addField("PhotoViewer", "galleryButton", galleryField);
                }
            }
        }

        // SecretMediaViewer#closePhoto & openMedia & onClose
        String secretViewerDesc = DexScanner.javaToDesc(ClassNames.SECRET_MEDIA_VIEWER);
        DexScanner.MethodInfo bestClosePhoto = null;
        for (DexScanner.MethodInfo m : scanner.getMethods(secretViewerDesc)) {
            if (!m.isStatic && "Z".equals(m.returnDesc) && m.paramDescs.length == 2
                    && "Z".equals(m.paramDescs[0]) && "Z".equals(m.paramDescs[1])) {
                if (bestClosePhoto == null || m.getInsnsSize() > bestClosePhoto.getInsnsSize()) {
                    bestClosePhoto = m;
                }
            }
        }
        if (bestClosePhoto != null) {
            ctx.addMethod("SecretMediaViewer", "closePhoto", bestClosePhoto.name);
        }

        if (msgObjDesc != null) {
            DexScanner.MethodInfo openMediaMethod = null;
            for (DexScanner.MethodInfo m : scanner.getMethods(secretViewerDesc)) {
                if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 4
                        && msgObjDesc.equals(m.paramDescs[0])) {
                    if (openMediaMethod == null || m.getInsnsSize() > openMediaMethod.getInsnsSize()) {
                        openMediaMethod = m;
                    }
                }
            }
            String resolvedOnClose = null;
            if (openMediaMethod != null) {
                ctx.addMethod("SecretMediaViewer", "openMedia", openMediaMethod.name);
                for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(secretViewerDesc, openMediaMethod.name, openMediaMethod.paramDescs, secretViewerDesc)) {
                    if ("Ljava/lang/Runnable;".equals(wf.typeDesc)) {
                        resolvedOnClose = wf.name;
                        ctx.addField("SecretMediaViewer", "onClose", wf.name);
                        break;
                    }
                }
            }
            if (resolvedOnClose == null && bestClosePhoto != null) {
                // Fallback when openMedia was R8-inlined: closePhoto writes onOpenAnimation 3x & onClose once (and reads onClose >= 2x)
                Map<String, Integer> readCounts = new LinkedHashMap<>();
                for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                        secretViewerDesc, bestClosePhoto.name, bestClosePhoto.paramDescs, secretViewerDesc)) {
                    if ("Ljava/lang/Runnable;".equals(rf.typeDesc)) {
                        readCounts.put(rf.name, readCounts.getOrDefault(rf.name, 0) + 1);
                    }
                }
                Map<String, Integer> writeCounts = new LinkedHashMap<>();
                for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(
                        secretViewerDesc, bestClosePhoto.name, bestClosePhoto.paramDescs, secretViewerDesc)) {
                    if ("Ljava/lang/Runnable;".equals(wf.typeDesc)) {
                        writeCounts.put(wf.name, writeCounts.getOrDefault(wf.name, 0) + 1);
                    }
                }
                for (Map.Entry<String, Integer> e : readCounts.entrySet()) {
                    if (e.getValue() >= 2 && Integer.valueOf(1).equals(writeCounts.get(e.getKey()))) {
                        resolvedOnClose = e.getKey();
                        break;
                    }
                }
                if (resolvedOnClose != null) {
                    ctx.addField("SecretMediaViewer", "onClose", resolvedOnClose);
                }
            }

            ctx.addClass(ClassNames.MESSAGE_OBJECT, msgObjDesc);
            ctx.addField("MessageObject", "messageOwner",
                    scanner.findSingleField(msgObjDesc, false, DexScanner.javaToDesc(ClassNames.MESSAGE)));
            String instDialogId = scanner.findSingleMethod(msgObjDesc, false, "J");
            if (instDialogId != null) {
                ctx.addMethod("MessageObject", "getDialogId", instDialogId);
            } else {
                String msgDesc = ctx.resolvedDescOrRaw(ClassNames.MESSAGE);
                String staticDialogId = scanner.findSingleMethod(msgObjDesc, true, "J", msgDesc);
                if (staticDialogId == null) {
                    for (DexScanner.MethodInfo m : scanner.getMethods(msgObjDesc)) {
                        if (m.isStatic && "J".equals(m.returnDesc) && m.paramDescs.length == 1
                                && msgDesc.equals(m.paramDescs[0]) && m.readsFieldNamed("dialog_id")) {
                            staticDialogId = m.name;
                            break;
                        }
                    }
                }
                if (staticDialogId != null) {
                    ctx.addMethod("MessageObject", "getDialogId", staticDialogId);
                }
            }
            DexScanner.MethodInfo isSecretMethod = null;
            DexScanner.MethodInfo bestCanForward = null;
            boolean exactCanForward = false;
            String secretMsgDesc = "Lorg/telegram/tgnet/TLRPC$TL_message_secret;";
            for (DexScanner.MethodInfo m : scanner.getMethods(msgObjDesc)) {
                if (!m.isStatic && "Z".equals(m.returnDesc) && m.paramDescs.length == 0) {
                    if (m.readsFieldNamed("voice")) {
                        ctx.addMethod("MessageObject", "isVoice", m.name);
                    } else if ("canForwardMessage".equals(m.name)) {
                        bestCanForward = m;
                        exactCanForward = true;
                    } else if (!exactCanForward && m.readsFieldNamed("noforwards")) {
                        if (bestCanForward == null || m.getInsnsSize() < bestCanForward.getInsnsSize()) {
                            bestCanForward = m;
                        }
                    } else if (m.checksInstanceOf(secretMsgDesc)) {
                        if (isSecretMethod == null || m.getInsnsSize() < isSecretMethod.getInsnsSize()) {
                            isSecretMethod = m;
                        }
                    }
                }
            }
            if (bestCanForward != null) {
                ctx.addMethod("MessageObject", "canForwardMessage", bestCanForward.name);
            }
            if (isSecretMethod == null) {
                for (DexScanner.MethodInfo m : scanner.getMethods(msgObjDesc)) {
                    if (!m.isStatic && "Z".equals(m.returnDesc) && m.paramDescs.length == 0
                            && (m.readsFieldNamed("destroyTime") || m.readsFieldNamed("destroyTimeMillis"))) {
                        isSecretMethod = m;
                        break;
                    }
                }
            }
            if (isSecretMethod != null) {
                ctx.addMethod("MessageObject", "isSecret", isSecretMethod.name);
            }

            // Resolve TLRPC$MessageMedia#ttl_seconds and MessageObject#isSecretMedia()
            String msgMediaDesc = ctx.resolvedDescOrRaw("org.telegram.tgnet.TLRPC$MessageMedia");
            String ttlSecField = null;
            if (msgMediaDesc != null && MappingContext.hasFieldNamed(scanner, msgMediaDesc, "ttl_seconds")) {
                ttlSecField = "ttl_seconds";
                ctx.addField("TLRPC$MessageMedia", "ttl_seconds", ttlSecField);
            }
            if (MappingContext.hasZeroArgMethodNamed(scanner, msgObjDesc, "isSecretMedia")) {
                ctx.addMethod("MessageObject", "isSecretMedia", "isSecretMedia");
            } else if (msgMediaDesc != null && ttlSecField != null) {
                DexScanner.MethodInfo bestIsSecretMedia = null;
                for (DexScanner.MethodInfo m : scanner.getMethods(msgObjDesc)) {
                    if (m.isStatic || !"Z".equals(m.returnDesc) || m.paramDescs.length != 0) continue;
                    boolean readsTtlSec = false;
                    for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                            msgObjDesc, m.name, m.paramDescs, msgMediaDesc)) {
                        if (ttlSecField.equals(rf.name) && "I".equals(rf.typeDesc)) {
                            readsTtlSec = true;
                            break;
                        }
                    }
                    if (!readsTtlSec) continue;
                    // isSecretMedia() reads both TLRPC$Message.ttl and TLRPC$MessageMedia.ttl_seconds
                    // (usually ~70-130 insns, vs shorter ~25-insn isRoundVideo/etc. helpers)
                    if (m.readsFieldNamed("ttl") || m.checksInstanceOf(secretMsgDesc)) {
                        if (bestIsSecretMedia == null || m.getInsnsSize() < bestIsSecretMedia.getInsnsSize()) {
                            bestIsSecretMedia = m;
                        }
                    }
                }
                if (bestIsSecretMedia != null) {
                    ctx.addMethod("MessageObject", "isSecretMedia", bestIsSecretMedia.name);
                }
            }
            resolveMessageObjectAudio(ctx, scanner, msgObjDesc);
        }

        if (chatActDesc != null) {
            ctx.addClass(ClassNames.CHAT_ACTIVITY, chatActDesc);
            String chatCreateView = MappingContext.hasMethodNamed(scanner, chatActDesc, "createView")
                    ? "createView"
                    : scanner.findSingleMethod(chatActDesc, false, "Landroid/view/View;", "Landroid/content/Context;");
            ctx.addMethod("ChatActivity", "createView", chatCreateView);

            String chatSwipeBack = scanner.findSingleMethod(chatActDesc, false, "Z", "Landroid/view/MotionEvent;");
            if (chatSwipeBack == null) chatSwipeBack = ctx.methodMap.get("BaseFragment#isSwipeBackEnabled");
            if (chatSwipeBack != null) ctx.addMethod("ChatActivity", "isSwipeBackEnabled", chatSwipeBack);

            String scrollToMsg = resolveScrollToMessageIdMethod(scanner, chatActDesc);
            if (scrollToMsg != null) {
                ctx.addMethod("ChatActivity", "scrollToMessageId", scrollToMsg);
            }
            String fillMenuName = null;
            String[] fillMenuParams = null;
            if (msgObjDesc != null) {
                String[][] fillMenuVariants = new String[][]{
                        {msgObjDesc, "Ljava/util/ArrayList;", "Ljava/util/ArrayList;", "Ljava/util/ArrayList;"},
                        {msgObjDesc, msgObjDesc, "Ljava/util/ArrayList;", "Ljava/util/ArrayList;", "Ljava/util/ArrayList;"},
                        {msgObjDesc, "Ljava/util/ArrayList;", "Ljava/util/ArrayList;", "Ljava/util/ArrayList;", "Ljava/lang/CharSequence;"},
                        {msgObjDesc, "Ljava/util/ArrayList;", "Ljava/util/ArrayList;", "Ljava/util/ArrayList;", "Landroid/view/View;"},
                        {msgObjDesc, "Ljava/util/ArrayList;", "Ljava/util/ArrayList;", "Ljava/util/ArrayList;", "Ljava/util/HashMap;"},
                        {msgObjDesc, "Ljava/util/ArrayList;", "Ljava/util/ArrayList;", "Ljava/util/ArrayList;", "Ljava/util/ArrayList;", "Ljava/util/ArrayList;", "Ljava/util/ArrayList;"}
                };
                for (String[] variant : fillMenuVariants) {
                    fillMenuName = scanner.findSingleMethod(chatActDesc, false, "V", variant);
                    if (fillMenuName != null) {
                        fillMenuParams = variant;
                        break;
                    }
                }
                if (fillMenuName == null) {
                    DexScanner.MethodInfo bestFillMenu = null;
                    for (DexScanner.MethodInfo m : scanner.getMethods(chatActDesc)) {
                        if (m.isStatic || !"V".equals(m.returnDesc) || m.paramDescs.length < 4
                                || !msgObjDesc.equals(m.paramDescs[0]) || m.getInsnsSize() <= 1000) {
                            continue;
                        }
                        int alCount = 0;
                        for (String p : m.paramDescs) {
                            if ("Ljava/util/ArrayList;".equals(p)) alCount++;
                        }
                        if (alCount >= 3 && (bestFillMenu == null || m.getInsnsSize() > bestFillMenu.getInsnsSize())) {
                            bestFillMenu = m;
                        }
                    }
                    if (bestFillMenu != null) {
                        fillMenuName = bestFillMenu.name;
                        fillMenuParams = bestFillMenu.paramDescs;
                    }
                }
                ctx.addMethod("ChatActivity", "fillMessageMenu", fillMenuName);
                String getMsgTypeName = scanner.findMethodByString(chatActDesc, "attheme", false, "I", msgObjDesc);
                if (getMsgTypeName != null) {
                    ctx.addMethod("ChatActivity", "getMessageType", getMsgTypeName);
                }
                boolean ttlObf = !MappingContext.hasFieldNamed(scanner, DexScanner.javaToDesc(ClassNames.MESSAGE), "ttl");
                for (DexScanner.MethodInfo m : scanner.getMethods(chatActDesc)) {
                    if (!m.isStatic && !"V".equals(m.returnDesc)) {
                        boolean nonStdRet = m.returnDesc.startsWith("L")
                                && !m.returnDesc.startsWith("Ljava/") && !m.returnDesc.startsWith("Landroid/");
                        if (m.paramDescs.length == 2 && msgObjDesc.equals(m.paramDescs[0]) && "Z".equals(m.paramDescs[1])
                                && ((m.readsFieldNamed("ttl") && m.readsFieldNamed("destroyTime"))
                                    || (ttlObf && m.containsConstInt(0x7FFFFFFF) && nonStdRet))) {
                            ctx.addMethod("ChatActivity", "sendSecretMessageRead", m.name);
                        } else if (m.paramDescs.length == 1 && msgObjDesc.equals(m.paramDescs[0])
                                && m.containsConstInt(0x7FFFFFFF)
                                && (m.readsFieldNamed("ttl") || (ttlObf && nonStdRet))) {
                            ctx.addMethod("ChatActivity", "sendSecretMediaDelete", m.name);
                        }
                    }
                }
            }
            DexScanner.MethodInfo bestOpt = null;
            for (DexScanner.MethodInfo m : scanner.getMethods(chatActDesc)) {
                if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 1 && "I".equals(m.paramDescs[0])) {
                    if (bestOpt == null || m.getInsnsSize() > bestOpt.getInsnsSize()) {
                        bestOpt = m;
                    }
                } else if (!m.isStatic && "Z".equals(m.returnDesc) && m.paramDescs.length == 0 && m.readsFieldNamed("noforwards")) {
                    ctx.addMethod("ChatActivity", "hasSelectedNoforwardsMessage", m.name);
                }
            }
            if (bestOpt != null && bestOpt.getInsnsSize() > 500) {
                ctx.addMethod("ChatActivity", "processSelectedOption", bestOpt.name);
            }
            if (msgObjDesc != null) {
                String probeMethod = fillMenuName != null ? fillMenuName : (bestOpt != null ? bestOpt.name : null);
                String[] probeParams = fillMenuName != null
                        ? fillMenuParams
                        : (bestOpt != null ? new String[]{"I"} : null);
                if (probeMethod != null && probeParams != null) {
                    Map<String, Integer> moReads = new HashMap<>();
                    for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(chatActDesc, probeMethod, probeParams, chatActDesc)) {
                        if (msgObjDesc.equals(rf.typeDesc)) {
                            Integer c = moReads.get(rf.name);
                            moReads.put(rf.name, c == null ? 1 : c + 1);
                        }
                    }
                    String bestSelectedObj = null;
                    int bestReads = 0;
                    for (Map.Entry<String, Integer> e : moReads.entrySet()) {
                        if (e.getValue() > bestReads) {
                            bestReads = e.getValue();
                            bestSelectedObj = e.getKey();
                        }
                    }
                    if (bestSelectedObj != null) {
                        ctx.addField("ChatActivity", "selectedObject", bestSelectedObj);
                    }
                }
            }

            UiMappingResolver.resolveChatPinnedMessageView(ctx, scanner, chatActDesc);
            UiMappingResolver.resolveChatForwardPanelTargets(ctx, scanner, chatActDesc);
            UiMappingResolver.resolveChatPullUpTargets(ctx, scanner, chatActDesc, baseFragmentDesc);
            resolveChatActivityFeedAdapter(ctx, scanner, chatActDesc);
        }

        if (pvProviderDesc != null) {
            ctx.addClass(ClassNames.PHOTO_VIEWER_PROVIDER, pvProviderDesc);
            if (msgObjDesc != null) {
                for (DexScanner.MethodInfo m : scanner.getMethods(pvProviderDesc)) {
                    if (!m.isStatic && m.paramDescs.length == 5 && msgObjDesc.equals(m.paramDescs[0])
                            && "I".equals(m.paramDescs[2]) && "Z".equals(m.paramDescs[3]) && "Z".equals(m.paramDescs[4])) {
                        ctx.addMethod("PhotoViewer$PhotoViewerProvider", "getPlaceForPhoto", m.name);
                        String placeDesc = m.returnDesc;
                        if (placeDesc != null && placeDesc.startsWith("L")) {
                            ctx.addClass("org.telegram.ui.PhotoViewer$PlaceProviderObject", placeDesc);
                            String imgRecvField = scanner.findSingleField(placeDesc, false, "Lorg/telegram/messenger/ImageReceiver;");
                            if (imgRecvField != null) {
                                ctx.addField("PhotoViewer$PlaceProviderObject", "imageReceiver", imgRecvField);
                            }
                        }
                        break;
                    }
                }
            }
        }

        // 3. BaseController subclasses
        String msgCtrlDesc = null;
        String userConfigDesc = null;
        boolean tgnetObfuscated = !MappingContext.hasClass(scanner, DexScanner.javaToDesc(ClassNames.MESSAGE))
                || !MappingContext.hasClass(scanner, DexScanner.javaToDesc(ClassNames.TL_OBJECT))
                || !MappingContext.hasClass(scanner, DexScanner.javaToDesc(ClassNames.TL_UPDATE_DELETE_MESSAGES));
        String tlObjectDescEarly = TgnetMappingResolver.extractConnectionsManagerTypes(ctx, scanner);
        if (tgnetObfuscated) {
            TgnetMappingResolver.resolveObfuscatedTgnetBase(ctx, scanner, msgObjDesc, chatActDesc);
            resolveObfuscatedNoForwardsMethods(ctx, scanner, msgObjDesc, chatActDesc);
        }
        String tlObjectDesc = ctx.resolvedDescOrRaw(ClassNames.TL_OBJECT);
        if (tlObjectDescEarly != null && DexScanner.javaToDesc(ClassNames.TL_OBJECT).equals(tlObjectDesc)) {
            tlObjectDesc = tlObjectDescEarly;
        }
        String sponsoredReqDescHint = null;
        if (tgnetObfuscated) {
            sponsoredReqDescHint = TgnetMappingResolver.resolveObfuscatedTgnetConstructors(ctx, scanner, tlObjectDesc);
        }
        String tlEncChatDesc = ctx.resolvedDescOrRaw(ClassNames.TLRPC_ENCRYPTED_CHAT);
        String tlMessageDesc = ctx.resolvedDescOrRaw(ClassNames.MESSAGE);

        if (baseControllerDesc != null) {
            userConfigDesc = MappingContext.findClassByStringsWithFallback(scanner, "Lorg/telegram/messenger/", baseControllerDesc, "userconfing");
            if (userConfigDesc == null) {
                userConfigDesc = MappingContext.findClassByStringsWithFallback(scanner, "Lorg/telegram/messenger/", baseControllerDesc, "userconfig");
            }
            if (userConfigDesc != null) {
                ctx.addClass(ClassNames.USER_CONFIG, userConfigDesc);
                if (baseFragmentDesc != null) {
                    ctx.addMethod("BaseFragment", "getUserConfig",
                            scanner.findSingleMethod(baseFragmentDesc, false, userConfigDesc));
                }
                String getInstName = scanner.findSingleMethod(userConfigDesc, true, userConfigDesc, "I");
                ctx.addMethod("UserConfig", "getInstance", getInstName);
                String selectedAccField = resolveSelectedAccountField(scanner, userConfigDesc, getInstName);
                ctx.addField("UserConfig", "selectedAccount", selectedAccField);
                if (tgnetObfuscated && tlObjectDesc != null) {
                    for (DexScanner.MethodInfo m : scanner.getMethods(userConfigDesc)) {
                        if (!m.isStatic && m.paramDescs.length == 0
                                && scanner.isSubclassOf(m.returnDesc, tlObjectDesc)
                                && scanner.getFields(m.returnDesc).size() >= 40) {
                            ctx.addClass(ClassNames.TLRPC_USER, m.returnDesc);
                            ctx.addMethod("UserConfig", "getCurrentUser", m.name);
                            break;
                        }
                    }
                } else {
                    ctx.addMethod("UserConfig", "getCurrentUser",
                            scanner.findSingleMethod(userConfigDesc, false, DexScanner.javaToDesc(ClassNames.TLRPC_USER)));
                }
                ctx.addMethod("UserConfig", "getClientUserId",
                        scanner.findSingleMethod(userConfigDesc, false, "J"));
                for (DexScanner.MethodInfo m : scanner.getMethods(userConfigDesc)) {
                    if (!m.isStatic && "Z".equals(m.returnDesc) && m.paramDescs.length == 0 && m.readsFieldNamed("premium")) {
                        ctx.addMethod("UserConfig", "isPremium", m.name);
                        break;
                    }
                }
                if (!ctx.methodMap.containsKey("UserConfig#isPremium")) {
                    String tlUserDescForPrem = ctx.resolvedDescOrRaw(ClassNames.TLRPC_USER);
                    for (DexScanner.MethodInfo m : scanner.getMethods(userConfigDesc)) {
                        if (!m.isStatic && "Z".equals(m.returnDesc) && m.paramDescs.length == 0) {
                            boolean readsUserField = false;
                            boolean readsLockObj = false;
                            for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                                    userConfigDesc, m.name, new String[0], null)) {
                                if (tlUserDescForPrem.equals(rf.typeDesc)) readsUserField = true;
                                else if ("Ljava/lang/Object;".equals(rf.typeDesc)) readsLockObj = true;
                            }
                            if (readsUserField && !readsLockObj) {
                                ctx.addMethod("UserConfig", "isPremium", m.name);
                                break;
                            }
                        }
                    }
                }
                String resolvedUserDesc = ctx.resolvedDescOrRaw(ClassNames.TLRPC_USER);
                if (!MappingContext.hasFieldNamed(scanner, resolvedUserDesc, "phone")) {
                    TgnetMappingResolver.resolveUserStringFields(ctx, scanner, resolvedUserDesc);
                }
                TgnetMappingResolver.resolveUserContactFields(ctx, scanner, resolvedUserDesc);
            }

            String msgStorageDesc = MappingContext.findClassByStringsWithFallback(scanner, "Lorg/telegram/messenger/", baseControllerDesc, "DELETE FROM media_counts_v2");
            if (msgStorageDesc != null) {
                ctx.addClass(ClassNames.MESSAGES_STORAGE, msgStorageDesc);
                ctx.addMethod("MessagesStorage", "getInstance",
                        MappingContext.hasMethodNamed(scanner, msgStorageDesc, "getInstance")
                                ? "getInstance"
                                : scanner.findSingleMethod(msgStorageDesc, true, msgStorageDesc, "I"));
                ctx.addMethod("MessagesStorage", "getDatabase",
                        MappingContext.hasMethodNamed(scanner, msgStorageDesc, "getDatabase")
                                ? "getDatabase"
                                : scanner.findSingleMethod(msgStorageDesc, false, "Lorg/telegram/SQLite/SQLiteDatabase;"));
                ctx.addMethod("MessagesStorage", "markMessagesAsDeleted",
                        MappingContext.hasMethodNamed(scanner, msgStorageDesc, "markMessagesAsDeleted")
                                ? "markMessagesAsDeleted"
                                : scanner.findSingleMethod(msgStorageDesc, false, "Ljava/util/ArrayList;",
                                "J", "Ljava/util/ArrayList;", "Z", "Z", "I", "I"));
                String markMaxId = null;
                int markMaxIdCount = 0;
                for (DexScanner.MethodInfo m : scanner.getMethods(msgStorageDesc)) {
                    if (!m.isStatic && m.paramDescs.length == 4
                            && "J".equals(m.paramDescs[0]) && "I".equals(m.paramDescs[1])
                            && "Z".equals(m.paramDescs[2]) && "Z".equals(m.paramDescs[3])
                            && m.getInsnsSize() <= 60) {
                        markMaxId = m.name;
                        markMaxIdCount++;
                    }
                }
                if (markMaxIdCount == 1 && markMaxId != null) {
                    ctx.addMethod("MessagesStorage", "markMessagesAsDeletedMaxId", markMaxId);
                }
                String tlMsgsDesc = ctx.resolvedDescOrRaw(ClassNames.TL_MESSAGES_MESSAGES);
                if (!MappingContext.hasClass(scanner, tlMsgsDesc) && tlObjectDesc != null) {
                    final String tlObjForMsgs = tlObjectDesc;
                    String resolvedMsgsSuper = scanner.findClassByPredicate(null, (desc, fields, methods) -> {
                        if (!scanner.isSubclassOf(desc, tlObjForMsgs)) return false;
                        for (DexScanner.MethodInfo m : methods) {
                            if (m.codeOff == 0) continue;
                            if (m.containsConstInt(0x8c718e87) || m.containsConstInt(0xc776ba4e)) {
                                String sup = scanner.getSuperClass(desc);
                                return sup != null && !tlObjForMsgs.equals(sup) && scanner.isSubclassOf(sup, tlObjForMsgs);
                            }
                        }
                        return false;
                    });
                    if (resolvedMsgsSuper != null) {
                        String sup = scanner.getSuperClass(resolvedMsgsSuper);
                        if (sup != null) {
                            tlMsgsDesc = sup;
                            ctx.addClass(ClassNames.TL_MESSAGES_MESSAGES, tlMsgsDesc);
                        }
                    }
                }
                DexScanner.MethodInfo bestPutMsgs = null;
                boolean rawPutMsgs = false;
                for (DexScanner.MethodInfo m : scanner.getMethods(msgStorageDesc)) {
                    if (!m.isStatic && "V".equals(m.returnDesc) && !m.name.startsWith("lambda$")) {
                        for (String p : m.paramDescs) {
                            if (tlMsgsDesc.equals(p)) {
                                if ("putMessages".equals(m.name)) {
                                    bestPutMsgs = m;
                                    rawPutMsgs = true;
                                    break;
                                }
                                if (!rawPutMsgs && (bestPutMsgs == null || m.getInsnsSize() > bestPutMsgs.getInsnsSize())) {
                                    bestPutMsgs = m;
                                }
                                break;
                            }
                        }
                    }
                }
                if (bestPutMsgs != null) {
                    ctx.addMethod("MessagesStorage", "putMessages", bestPutMsgs.name);
                    String resolvedTlMsgsDesc = tlMsgsDesc;
                    if (!MappingContext.hasClass(scanner, tlMsgsDesc) && bestPutMsgs.paramDescs.length > 0 && bestPutMsgs.paramDescs[0].startsWith("L")) {
                        resolvedTlMsgsDesc = bestPutMsgs.paramDescs[0];
                        ctx.addClass(ClassNames.TL_MESSAGES_MESSAGES, resolvedTlMsgsDesc);
                    }
                    if (!MappingContext.hasFieldNamed(scanner, resolvedTlMsgsDesc, "messages")) {
                        final String baseMsgsDesc = resolvedTlMsgsDesc;
                        String[] foundMsgsFld = new String[1];
                        scanner.findClassByPredicate(null, (d, fs, ms) -> {
                            if (!baseMsgsDesc.equals(scanner.getSuperClass(d)) && !baseMsgsDesc.equals(d)) return false;
                            for (DexScanner.MethodInfo sm : ms) {
                                if (!sm.isStatic && "V".equals(sm.returnDesc) && sm.paramDescs.length == 1 && sm.getInsnsSize() > 20) {
                                    List<String> arrReads = new ArrayList<>();
                                    for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(d, sm.name, sm.paramDescs, baseMsgsDesc)) {
                                        if ("Ljava/util/ArrayList;".equals(rf.typeDesc) && !arrReads.contains(rf.name)) {
                                            arrReads.add(rf.name);
                                        }
                                    }
                                    if (arrReads.size() >= 2) {
                                        foundMsgsFld[0] = arrReads.get(0);
                                        return true;
                                    }
                                }
                            }
                            return false;
                        });
                        if (foundMsgsFld[0] == null) {
                            for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                                    msgStorageDesc, bestPutMsgs.name, bestPutMsgs.paramDescs, baseMsgsDesc)) {
                                if ("Ljava/util/ArrayList;".equals(rf.typeDesc)) {
                                    foundMsgsFld[0] = rf.name;
                                    break;
                                }
                            }
                        }
                        if (foundMsgsFld[0] != null) {
                            ctx.addField("TLRPC$messages_Messages", "messages", foundMsgsFld[0]);
                        }
                    }
                }
                for (DexScanner.MethodInfo m : scanner.getMethods(msgStorageDesc)) {
                    if (!m.isStatic && m.paramDescs.length == 0
                            && (m.returnDesc.startsWith("Lorg/telegram/messenger/")
                            || (m.returnDesc.startsWith("L") && !m.returnDesc.startsWith("Ljava/") && !m.returnDesc.startsWith("Landroid/")
                            && scanner.isSubclassOf(m.returnDesc, "Ljava/lang/Thread;")))) {
                        boolean hasDelayedPost = false;
                        DexScanner.MethodInfo bestPostRun = null;
                        for (DexScanner.MethodInfo dm : scanner.getMethods(m.returnDesc)) {
                            if (!dm.isStatic && dm.paramDescs.length == 2
                                    && "Ljava/lang/Runnable;".equals(dm.paramDescs[0]) && "J".equals(dm.paramDescs[1])
                                    && ("Z".equals(dm.returnDesc) || "V".equals(dm.returnDesc))) {
                                hasDelayedPost = true;
                            } else if (!dm.isStatic && dm.paramDescs.length == 1
                                    && "Ljava/lang/Runnable;".equals(dm.paramDescs[0])
                                    && ("Z".equals(dm.returnDesc) || "V".equals(dm.returnDesc))) {
                                if ("postRunnable".equals(dm.name)) {
                                    bestPostRun = dm;
                                } else if (bestPostRun == null || (!"postRunnable".equals(bestPostRun.name) && dm.getInsnsSize() < bestPostRun.getInsnsSize())) {
                                    bestPostRun = dm;
                                }
                            }
                        }
                        if (hasDelayedPost && bestPostRun != null) {
                            ctx.addMethod("MessagesStorage", "getStorageQueue", m.name);
                            ctx.addClass("org.telegram.messenger.DispatchQueue", m.returnDesc);
                            ctx.addMethod("DispatchQueue", "postRunnable", bestPostRun.name);
                            String utilDesc = DexScanner.javaToDesc(ClassNames.UTILITIES);
                            if (MappingContext.hasFieldNamed(scanner, utilDesc, "stageQueue")) {
                                ctx.addField("Utilities", "stageQueue", "stageQueue");
                            } else {
                                String threadFallback = null;
                                for (DexScanner.FieldInfo wf : scanner.getWrittenStaticFieldsInMethod(utilDesc, "<clinit>", new String[0], utilDesc)) {
                                    if (m.returnDesc.equals(wf.typeDesc)
                                            || scanner.isSubclassOf(wf.typeDesc, m.returnDesc)
                                            || scanner.isSubclassOf(m.returnDesc, wf.typeDesc)) {
                                        ctx.addField("Utilities", "stageQueue", wf.name);
                                        threadFallback = null;
                                        break;
                                    }
                                    if (threadFallback == null && scanner.isSubclassOf(wf.typeDesc, "Ljava/lang/Thread;")) {
                                        threadFallback = wf.name;
                                    }
                                }
                                if (threadFallback != null) {
                                    ctx.addField("Utilities", "stageQueue", threadFallback);
                                }
                            }
                            break;
                        }
                    }
                }
                if (!ctx.classMap.containsKey("org.telegram.messenger.DispatchQueue")) {
                    // Fallback when MessagesStorage#getStorageQueue is R8-inlined (e.g. Momogram)
                    String dqDesc = scanner.findClassByPredicate(null, (d, fs, ms) -> {
                        if (!"Ljava/lang/Thread;".equals(scanner.getSuperClass(d))) return false;
                        boolean has1 = false, has2 = false;
                        for (DexScanner.MethodInfo dm : ms) {
                            if (!dm.isStatic && dm.paramDescs.length == 1 && "Ljava/lang/Runnable;".equals(dm.paramDescs[0])
                                    && ("Z".equals(dm.returnDesc) || "V".equals(dm.returnDesc))) {
                                has1 = true;
                            } else if (!dm.isStatic && dm.paramDescs.length == 2
                                    && "Ljava/lang/Runnable;".equals(dm.paramDescs[0]) && "J".equals(dm.paramDescs[1])
                                    && ("Z".equals(dm.returnDesc) || "V".equals(dm.returnDesc))) {
                                has2 = true;
                            }
                        }
                        return has1 && has2;
                    });
                    if (dqDesc != null) {
                        ctx.addClass("org.telegram.messenger.DispatchQueue", dqDesc);
                        DexScanner.MethodInfo bestPostRun = null;
                        for (DexScanner.MethodInfo dm : scanner.getMethods(dqDesc)) {
                            if (!dm.isStatic && dm.paramDescs.length == 1 && "Ljava/lang/Runnable;".equals(dm.paramDescs[0])
                                    && ("Z".equals(dm.returnDesc) || "V".equals(dm.returnDesc))) {
                                if ("postRunnable".equals(dm.name)) {
                                    bestPostRun = dm;
                                    break;
                                }
                                if (bestPostRun == null || dm.getInsnsSize() < bestPostRun.getInsnsSize()) {
                                    bestPostRun = dm;
                                }
                            }
                        }
                        if (bestPostRun != null) {
                            ctx.addMethod("DispatchQueue", "postRunnable", bestPostRun.name);
                        }
                        String utilDesc = DexScanner.javaToDesc(ClassNames.UTILITIES);
                        if (MappingContext.hasFieldNamed(scanner, utilDesc, "stageQueue")) {
                            ctx.addField("Utilities", "stageQueue", "stageQueue");
                        } else {
                            String threadFallback = null;
                            for (DexScanner.FieldInfo wf : scanner.getWrittenStaticFieldsInMethod(utilDesc, "<clinit>", new String[0], utilDesc)) {
                                if (dqDesc.equals(wf.typeDesc)
                                        || scanner.isSubclassOf(wf.typeDesc, dqDesc)
                                        || scanner.isSubclassOf(dqDesc, wf.typeDesc)) {
                                    ctx.addField("Utilities", "stageQueue", wf.name);
                                    threadFallback = null;
                                    break;
                                }
                                if (threadFallback == null && scanner.isSubclassOf(wf.typeDesc, "Ljava/lang/Thread;")) {
                                    threadFallback = wf.name;
                                }
                            }
                            if (threadFallback != null) {
                                ctx.addField("Utilities", "stageQueue", threadFallback);
                            }
                        }
                    }
                }
            }

            msgCtrlDesc = MappingContext.findClassByStringsWithFallback(scanner, "Lorg/telegram/messenger/", baseControllerDesc, "telegramAntispamUserId");
            if (msgCtrlDesc != null) {
                ctx.addClass(ClassNames.MESSAGES_CONTROLLER, msgCtrlDesc);
                ctx.addMethod("MessagesController", "getInstance",
                        MappingContext.hasMethodNamed(scanner, msgCtrlDesc, "getInstance")
                                ? "getInstance"
                                : scanner.findSingleMethod(msgCtrlDesc, true, msgCtrlDesc, "I"));
                if (msgStorageDesc != null) {
                    String getMs = MappingContext.hasMethodNamed(scanner, baseControllerDesc, "getMessagesStorage")
                            || MappingContext.hasMethodNamed(scanner, msgCtrlDesc, "getMessagesStorage")
                            ? "getMessagesStorage"
                            : scanner.findSingleMethod(baseControllerDesc, false, msgStorageDesc);
                    if (getMs == null) {
                        getMs = scanner.findSingleMethod(msgCtrlDesc, false, msgStorageDesc);
                    }
                    if (getMs != null) {
                        ctx.addMethod("MessagesController", "getMessagesStorage", getMs);
                    }
                }
                String tlUserDesc = ctx.resolvedDescOrRaw(ClassNames.TLRPC_USER);
                if (tgnetObfuscated && tlObjectDesc != null) {
                    String bestChatMeth = null;
                    String bestChatDesc = null;
                    int bestChatFields = 0;
                    for (DexScanner.MethodInfo m : scanner.getMethods(msgCtrlDesc)) {
                        if (!m.isStatic && m.paramDescs.length == 1
                                && "Ljava/lang/Long;".equals(m.paramDescs[0])
                                && !m.returnDesc.equals(tlUserDesc)
                                && scanner.isSubclassOf(m.returnDesc, tlObjectDesc)) {
                            int fCnt = scanner.getFields(m.returnDesc).size();
                            if (fCnt >= 40 && fCnt > bestChatFields) {
                                bestChatFields = fCnt;
                                bestChatMeth = m.name;
                                bestChatDesc = m.returnDesc;
                            }
                        }
                    }
                    if (bestChatDesc != null) {
                        ctx.addClass(ClassNames.TLRPC_CHAT, bestChatDesc);
                        ctx.addMethod("MessagesController", "getChat", bestChatMeth);
                    }
                }
                String tlChatDesc = ctx.resolvedDescOrRaw(ClassNames.TLRPC_CHAT);
                if (tgnetObfuscated) {
                    TgnetMappingResolver.resolveObfuscatedChatFlags(ctx, scanner);
                }
                String isChatNoForwardsM = scanner.findSingleMethod(msgCtrlDesc, false, "Z", tlChatDesc);
                if (isChatNoForwardsM == null) {
                    isChatNoForwardsM = resolveIsChatNoForwards(ctx, scanner, msgCtrlDesc, tlChatDesc);
                }
                ctx.addMethod("MessagesController", "isChatNoForwards", isChatNoForwardsM);
                if (!ctx.methodMap.containsKey("MessagesController#getChat")) {
                    String getChatBoxed = scanner.findSingleMethod(msgCtrlDesc, false, tlChatDesc, "Ljava/lang/Long;");
                    if (getChatBoxed != null) {
                        ctx.addMethod("MessagesController", "getChat", getChatBoxed);
                    } else {
                        String getChatPrim = scanner.findSingleMethod(msgCtrlDesc, false, tlChatDesc, "J");
                        if (getChatPrim != null) {
                            ctx.addMethod("MessagesController", "getChat", getChatPrim);
                        }
                    }
                }
                String getUserBoxed = scanner.findSingleMethod(msgCtrlDesc, false, tlUserDesc, "Ljava/lang/Long;");
                if (getUserBoxed != null) {
                    ctx.addMethod("MessagesController", "getUser", getUserBoxed);
                } else {
                    String getUserPrim = scanner.findSingleMethod(msgCtrlDesc, false, tlUserDesc, "J");
                    if (getUserPrim != null) {
                        ctx.addMethod("MessagesController", "getUser", getUserPrim);
                    }
                }
                String inputUserDesc = ctx.resolvedDescOrRaw(ClassNames.TLRPC_INPUT_USER);
                if (MappingContext.hasClass(scanner, inputUserDesc) && MappingContext.hasClass(scanner, tlUserDesc)) {
                    String getInputUserM = null;
                    for (DexScanner.MethodInfo m : scanner.getMethods(msgCtrlDesc)) {
                        if (!m.isStatic && inputUserDesc.equals(m.returnDesc)
                                && m.paramDescs.length == 1 && tlUserDesc.equals(m.paramDescs[0])) {
                            if ("getInputUser".equals(m.name)) {
                                getInputUserM = m.name;
                                break;
                            }
                            if (getInputUserM == null) {
                                getInputUserM = m.name;
                            }
                        }
                    }
                    if (getInputUserM != null) {
                        ctx.addMethod("MessagesController", "getInputUser", getInputUserM);
                    }
                }
                String userFullDesc = ctx.resolvedDescOrRaw(ClassNames.TLRPC_USER_FULL);
                String getUserFullM = null;
                String isUserNoForwardsM = null;
                if (MappingContext.hasClass(scanner, userFullDesc)) {
                    getUserFullM = MappingContext.hasMethodNamed(scanner, msgCtrlDesc, "getUserFull")
                            ? "getUserFull"
                            : scanner.findSingleMethod(msgCtrlDesc, false, userFullDesc, "J");
                    if (getUserFullM != null) {
                        ctx.addMethod("MessagesController", "getUserFull", getUserFullM);
                    }
                    isUserNoForwardsM = resolveIsUserNoForwards(ctx, scanner, msgCtrlDesc, userFullDesc);
                    if (isUserNoForwardsM != null) {
                        ctx.addMethod("MessagesController", "isUserNoForwards", isUserNoForwardsM);
                    }
                }
                String isPeerNoForwardsM = resolveIsPeerNoForwards(
                        scanner, msgCtrlDesc, isChatNoForwardsM, isUserNoForwardsM, getUserFullM);
                if (isPeerNoForwardsM != null) {
                    ctx.addMethod("MessagesController", "isPeerNoForwards", isPeerNoForwardsM);
                }
                ctx.addMethod("MessagesController", "processUpdateArray",
                        MappingContext.hasMethodNamed(scanner, msgCtrlDesc, "processUpdateArray")
                                ? "processUpdateArray"
                                : scanner.findSingleMethod(msgCtrlDesc, false, "Z",
                                "Ljava/util/ArrayList;", "Ljava/util/ArrayList;", "Ljava/util/ArrayList;", "Z", "I"));
                String deleteMeth = MappingContext.hasMethodNamed(scanner, msgCtrlDesc, "deleteMessages")
                        ? "deleteMessages"
                        : scanner.findSingleMethod(msgCtrlDesc, false, "V",
                        "Ljava/util/ArrayList;", "Ljava/util/ArrayList;",
                        tlEncChatDesc,
                        "J", "Z", "I", "Z", "J", tlObjectDesc, "I", "Z", "I");
                if (deleteMeth == null) {
                    DexScanner.MethodInfo bestDel = null;
                    for (DexScanner.MethodInfo m : scanner.getMethods(msgCtrlDesc)) {
                        if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length >= 12 && m.paramDescs.length <= 15
                                && "Ljava/util/ArrayList;".equals(m.paramDescs[0])
                                && "Ljava/util/ArrayList;".equals(m.paramDescs[1])
                                && "J".equals(m.paramDescs[3]) && "Z".equals(m.paramDescs[4])
                                && "I".equals(m.paramDescs[5]) && "Z".equals(m.paramDescs[6])
                                && "J".equals(m.paramDescs[7])
                                && (tlObjectDesc.equals(m.paramDescs[8]) || tgnetObfuscated)
                                && "I".equals(m.paramDescs[9]) && "Z".equals(m.paramDescs[10])
                                && "I".equals(m.paramDescs[11])) {
                            if (bestDel == null || m.getInsnsSize() > bestDel.getInsnsSize()) {
                                bestDel = m;
                            }
                        }
                    }
                    if (bestDel != null) {
                        deleteMeth = bestDel.name;
                        if (tgnetObfuscated && !ctx.classMap.containsKey(ClassNames.TLRPC_ENCRYPTED_CHAT)) {
                            ctx.addClass(ClassNames.TLRPC_ENCRYPTED_CHAT, bestDel.paramDescs[2]);
                        }
                    }
                }
                ctx.addMethod("MessagesController", "deleteMessages", deleteMeth);
                String inputPeerDesc = ctx.resolvedDescOrRaw("org.telegram.tgnet.TLRPC$InputPeer");
                String deleteDialog7 = scanner.findSingleMethod(msgCtrlDesc, false, "V",
                        "J", "I", "I", "I", "Z", inputPeerDesc, "J");
                if (deleteDialog7 != null) {
                    ctx.addMethod("MessagesController", "deleteDialog7", deleteDialog7);
                }
                String procDiff = MappingContext.hasMethodNamed(scanner, msgCtrlDesc, "processNewDifferenceParams")
                        ? "processNewDifferenceParams"
                        : scanner.findMethodByString(msgCtrlDesc, "APPLY PTS", false, "V", "I", "I", "I");
                if (procDiff == null) {
                    procDiff = scanner.findMethodByString(msgCtrlDesc, "APPLY PTS", false, "V", "I", "I", "I", "I");
                }
                if (procDiff != null) {
                    ctx.addMethod("MessagesController", "processNewDifferenceParams", procDiff);
                }
                String inputChanDesc = ctx.resolvedDescOrRaw("org.telegram.tgnet.TLRPC$InputChannel");
                String chatDescResolved = ctx.resolvedDescOrRaw(ClassNames.TLRPC_CHAT);
                String inputChanChat = scanner.findSingleMethod(msgCtrlDesc, true, inputChanDesc, chatDescResolved);
                if (inputChanChat != null) {
                    ctx.addMethod("MessagesController", "getInputChannel", inputChanChat);
                } else {
                    ctx.addMethod("MessagesController", "getInputChannel",
                            scanner.findSingleMethod(msgCtrlDesc, true, inputChanDesc, "J"));
                }
                String dialogMsgsByIds = MappingContext.hasFieldNamed(scanner, msgCtrlDesc, "dialogMessagesByIds")
                        ? "dialogMessagesByIds"
                        : scanner.findSingleField(msgCtrlDesc, false, "Landroid/util/SparseArray;");
                if (dialogMsgsByIds == null && deleteMeth != null) {
                    for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(msgCtrlDesc, deleteMeth, null, msgCtrlDesc)) {
                        if ("Landroid/util/SparseArray;".equals(rf.typeDesc)) {
                            dialogMsgsByIds = rf.name;
                            break;
                        }
                    }
                }
                ctx.addField("MessagesController", "dialogMessagesByIds", dialogMsgsByIds);

                // Identify LongSparseArray type and dialogMessage field (raw check -> 2-arg delete helper -> deleteMessages read)
                TgnetMappingResolver.resolveDialogMessageField(ctx, scanner, msgCtrlDesc, deleteMeth);

                TgnetMappingResolver.resolveMessagesControllerExtras(ctx, scanner, msgCtrlDesc);
                TgnetMappingResolver.resolvePinnedDialogsMappings(ctx, scanner, msgCtrlDesc, msgStorageDesc);
                resolveBlockedPeersField(ctx, scanner, msgCtrlDesc);
                if (tlObjectDesc != null) {
                    String getUserOrChat = MappingContext.hasMethodNamed(scanner, msgCtrlDesc, "getUserOrChat")
                            ? "getUserOrChat"
                            : scanner.findSingleMethod(msgCtrlDesc, false, tlObjectDesc, "Ljava/lang/String;");
                    if (getUserOrChat != null) {
                        ctx.addMethod("MessagesController", "getUserOrChat", getUserOrChat);
                    }
                }
                if (chatActDesc != null) {
                    String jumpToDate = resolveJumpToDateMethod(scanner, chatActDesc, msgCtrlDesc);
                    if (jumpToDate != null) {
                        ctx.addMethod("ChatActivity", "jumpToDate", jumpToDate);
                    }
                }
            }

            String fileLoaderDesc = MappingContext.findClassByStringsWithFallback(scanner, "Lorg/telegram/messenger/", baseControllerDesc, "create load operation fileName=");
            if (fileLoaderDesc != null) {
                ctx.addClass(ClassNames.FILE_LOADER, fileLoaderDesc);
                ctx.addMethod("FileLoader", "getInstance",
                        scanner.findSingleMethod(fileLoaderDesc, true, fileLoaderDesc, "I"));
                DexScanner.MethodInfo bestGetDir = null;
                String imgLocDesc = null;
                for (DexScanner.MethodInfo m : scanner.getMethods(fileLoaderDesc)) {
                    if ("Ljava/io/File;".equals(m.returnDesc) && m.paramDescs.length == 1
                            && tlMessageDesc.equals(m.paramDescs[0])) {
                        ctx.addMethod("FileLoader", "getPathToMessage", m.name);
                    } else if ("Ljava/io/File;".equals(m.returnDesc) && m.paramDescs.length == 1
                            && tlObjectDesc.equals(m.paramDescs[0])) {
                        ctx.addMethod("FileLoader", "getPathToAttach", m.name);
                    } else if (m.isStatic && "Ljava/io/File;".equals(m.returnDesc) && m.paramDescs.length == 1
                            && "I".equals(m.paramDescs[0])) {
                        if (bestGetDir == null || m.getInsnsSize() > bestGetDir.getInsnsSize()) {
                            bestGetDir = m;
                        }
                    } else if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 4
                            && (ctx.resolvedDescOrRaw("org.telegram.tgnet.TLRPC$Document").equals(m.paramDescs[0])
                                || "Lorg/telegram/tgnet/TLRPC$Document;".equals(m.paramDescs[0]))
                            && "Ljava/lang/Object;".equals(m.paramDescs[1])
                            && "I".equals(m.paramDescs[2]) && "I".equals(m.paramDescs[3])) {
                        ctx.addMethod("FileLoader", "loadFileDocument", m.name);
                    } else if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 5
                            && m.paramDescs[0].startsWith("L")
                            && !m.paramDescs[0].startsWith("Ljava/")
                            && !m.paramDescs[0].startsWith("Landroid/")
                            && "Ljava/lang/Object;".equals(m.paramDescs[1])
                            && "Ljava/lang/String;".equals(m.paramDescs[2])
                            && "I".equals(m.paramDescs[3]) && "I".equals(m.paramDescs[4])) {
                        ctx.addMethod("FileLoader", "loadFileImage", m.name);
                        imgLocDesc = m.paramDescs[0];
                    }
                }
                if (bestGetDir != null) {
                    ctx.addMethod("FileLoader", "getDirectory", bestGetDir.name);
                }
                if (imgLocDesc != null) {
                    ctx.addClass(ClassNames.IMAGE_LOCATION, imgLocDesc);
                    String getLocalFile = scanner.findSingleMethod(fileLoaderDesc, false, "Ljava/io/File;", imgLocDesc);
                    if (getLocalFile != null) {
                        ctx.addMethod("FileLoader", "getLocalFile", getLocalFile);
                    }
                    String photoSizeDesc = ctx.resolvedDescOrRaw(ClassNames.TLRPC_PHOTO_SIZE);
                    String photoDesc = ctx.resolvedDescOrRaw(ClassNames.TLRPC_PHOTO);
                    String getForPhoto = scanner.findSingleMethod(imgLocDesc, true, imgLocDesc,
                            photoSizeDesc, photoDesc);
                    if (getForPhoto == null && (!"Lorg/telegram/tgnet/TLRPC$PhotoSize;".equals(photoSizeDesc)
                            || !"Lorg/telegram/tgnet/TLRPC$Photo;".equals(photoDesc))) {
                        getForPhoto = scanner.findSingleMethod(imgLocDesc, true, imgLocDesc,
                                "Lorg/telegram/tgnet/TLRPC$PhotoSize;", "Lorg/telegram/tgnet/TLRPC$Photo;");
                    }
                    if (getForPhoto == null) {
                        for (DexScanner.MethodInfo im : scanner.getMethods(imgLocDesc)) {
                            if (im.isStatic && imgLocDesc.equals(im.returnDesc) && im.paramDescs.length == 2
                                    && im.paramDescs[0].startsWith("L") && im.paramDescs[1].startsWith("L")
                                    && scanner.getFields(im.paramDescs[0]).size() >= 3
                                    && scanner.getFields(im.paramDescs[1]).size() >= 6) {
                                getForPhoto = im.name;
                                break;
                            }
                        }
                    }
                    if (getForPhoto != null) {
                        ctx.addMethod("ImageLocation", "getForPhoto", getForPhoto);
                    }
                }
            }

            // SendMessagesHelper, SendMessageParams, SendingMediaInfo, AccountInstance
            resolveSendMessagesHelper(ctx, scanner, baseControllerDesc);

            String notifCtrlDesc = MappingContext.findClassByStringsWithFallback(scanner, "Lorg/telegram/messenger/", baseControllerDesc, "show extra notifications chatId ");
            if (notifCtrlDesc != null) {
                ctx.addClass(ClassNames.NOTIFICATIONS_CONTROLLER, notifCtrlDesc);
                String lsaDesc = ctx.classMap.get(ClassNames.LONG_SPARES_ARRAY) != null
                        ? DexScanner.javaToDesc(ctx.classMap.get(ClassNames.LONG_SPARES_ARRAY))
                        : null;
                if (lsaDesc != null) {
                    ctx.addMethod("NotificationsController", "removeDeletedMessagesFromNotifications",
                            scanner.findSingleMethod(notifCtrlDesc, false, "V", lsaDesc, "Z"));
                }
                String processNewMsgs = MappingContext.hasMethodNamed(scanner, notifCtrlDesc, "processNewMessages")
                        ? "processNewMessages"
                        : scanner.findSingleMethod(notifCtrlDesc, false, "V",
                        "Ljava/util/ArrayList;", "Z", "Z", "Ljava/util/concurrent/CountDownLatch;");
                if (processNewMsgs != null) {
                    ctx.addMethod("NotificationsController", "processNewMessages", processNewMsgs);
                }
            }

            String downloadCtrlDesc = MappingContext.findClassByStringsWithFallback(scanner, "Lorg/telegram/messenger/", baseControllerDesc, "mobilePreset");
            if (downloadCtrlDesc != null) {
                ctx.addClass(ClassNames.DOWNLOAD_CONTROLLER, downloadCtrlDesc);
                if (msgObjDesc != null) {
                    String canDlObj = MappingContext.hasMethodNamed(scanner, downloadCtrlDesc, "canDownloadMedia")
                            ? "canDownloadMedia"
                            : scanner.findSingleMethod(downloadCtrlDesc, false, "Z", msgObjDesc);
                    if (canDlObj != null) {
                        ctx.addMethod("DownloadController", "canDownloadMediaObj", canDlObj);
                    }
                }
                if (tlMessageDesc != null) {
                    String canDlMsg = MappingContext.hasMethodNamed(scanner, downloadCtrlDesc, "canDownloadMedia")
                            ? "canDownloadMedia"
                            : scanner.findSingleMethod(downloadCtrlDesc, false, "I", tlMessageDesc);
                    if (canDlMsg != null) {
                        ctx.addMethod("DownloadController", "canDownloadMediaMsg", canDlMsg);
                    }
                }
            }

            resolveTranslateController(ctx, scanner, baseControllerDesc, msgObjDesc, userConfigDesc);
        }

        // 4. Other core messenger & UI classes
        String localeCtrlDesc = MappingContext.findClassByStringsWithFallback(scanner, "Lorg/telegram/messenger/", null, "LanguageName");
        if (localeCtrlDesc != null) {
            ctx.addClass(ClassNames.LOCALE_CONTROLLER, localeCtrlDesc);
            String localeGetInst = scanner.findSingleMethod(localeCtrlDesc, true, localeCtrlDesc);
            ctx.addMethod("LocaleController", "getInstance", localeGetInst);

            // LocaleController#getString: static (I) -> String (delegates to 2-arg getString(String, int) or (int, String))
            String localeGetString = null;
            String localeGetStringByKey = null;
            DexScanner.MethodInfo bestLocaleGetString = null;
            String bestTwoArgGetString = null;
            for (DexScanner.MethodInfo m : scanner.getMethods(localeCtrlDesc)) {
                if (!m.isStatic || !"Ljava/lang/String;".equals(m.returnDesc)
                        || m.paramDescs.length != 1 || !"I".equals(m.paramDescs[0])
                        || m.name.startsWith("lambda$")) {
                    continue;
                }
                String twoArgTarget = null;
                if (m.getInsnsSize() > 0) {
                    for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                            localeCtrlDesc, m.name, m.paramDescs, localeCtrlDesc)) {
                        if ("Ljava/lang/String;".equals(ref.returnDesc) && ref.paramDescs.length == 2
                                && (("I".equals(ref.paramDescs[0]) && "Ljava/lang/String;".equals(ref.paramDescs[1]))
                                || ("Ljava/lang/String;".equals(ref.paramDescs[0]) && "I".equals(ref.paramDescs[1])))) {
                            twoArgTarget = ref.name;
                            break;
                        }
                    }
                }
                if ("getString".equals(m.name)) {
                    localeGetString = m.name;
                    localeGetStringByKey = twoArgTarget != null ? twoArgTarget : "getString";
                    break;
                }
                if (twoArgTarget != null && (bestLocaleGetString == null
                        || m.getInsnsSize() < bestLocaleGetString.getInsnsSize())) {
                    bestLocaleGetString = m;
                    bestTwoArgGetString = twoArgTarget;
                }
            }
            if (localeGetString == null && bestLocaleGetString != null) {
                localeGetString = bestLocaleGetString.name;
                localeGetStringByKey = bestTwoArgGetString;
            }
            ctx.addMethod("LocaleController", "getString", localeGetString);
            if (localeGetStringByKey != null) {
                ctx.addMethod("LocaleController", "getStringByKey", localeGetStringByKey);
            }
            String isRtlField = scanner.findSingleField(localeCtrlDesc, true, "Z");
            if (isRtlField == null && chatActDesc != null) {
                Map<String, Integer> rtlReads = new HashMap<>();
                for (DexScanner.MethodInfo m : scanner.getMethods(chatActDesc)) {
                    for (DexScanner.FieldInfo rf : scanner.getReadStaticFieldsInMethod(chatActDesc, m.name, m.paramDescs, localeCtrlDesc)) {
                        if ("Z".equals(rf.typeDesc)) {
                            Integer c = rtlReads.get(rf.name);
                            rtlReads.put(rf.name, c == null ? 1 : c + 1);
                        }
                    }
                }
                int bestCount = 0;
                for (Map.Entry<String, Integer> e : rtlReads.entrySet()) {
                    if (e.getValue() > bestCount) {
                        bestCount = e.getValue();
                        isRtlField = e.getKey();
                    }
                }
            }
            ctx.addField("LocaleController", "isRTL", isRtlField);
            String getCurLocale = scanner.findSingleMethod(localeCtrlDesc, false, "Ljava/util/Locale;");
            if (getCurLocale != null) {
                ctx.addMethod("LocaleController", "getCurrentLocale", getCurLocale);
            }
            String curLocaleField = null;
            if (getCurLocale != null) {
                for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                        localeCtrlDesc, getCurLocale, new String[0], localeCtrlDesc)) {
                    if ("Ljava/util/Locale;".equals(rf.typeDesc)) {
                        curLocaleField = rf.name;
                        break;
                    }
                }
            }
            if (curLocaleField == null) {
                curLocaleField = scanner.findSingleField(localeCtrlDesc, false, "Ljava/util/Locale;");
            }
            if (curLocaleField == null) {
                Map<String, Integer> localeReads = new HashMap<>();
                for (DexScanner.MethodInfo m : scanner.getMethods(localeCtrlDesc)) {
                    if (m.isStatic || m.codeOff == 0) continue;
                    for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                            localeCtrlDesc, m.name, m.paramDescs, localeCtrlDesc)) {
                        if ("Ljava/util/Locale;".equals(rf.typeDesc)) {
                            localeReads.put(rf.name, localeReads.getOrDefault(rf.name, 0) + 1);
                        }
                    }
                }
                int bestReads = 0;
                for (Map.Entry<String, Integer> e : localeReads.entrySet()) {
                    if (e.getValue() > bestReads) {
                        bestReads = e.getValue();
                        curLocaleField = e.getKey();
                    }
                }
            }
            ctx.addField("LocaleController", "currentLocale", curLocaleField);
            String fmtShort = scanner.findSingleMethod(localeCtrlDesc, true, "Ljava/lang/String;", "I", "[I");
            if (fmtShort == null) {
                fmtShort = scanner.findSingleMethod(localeCtrlDesc, true, "Ljava/lang/String;", "[I", "I");
            }
            ctx.addMethod("LocaleController", "formatShortNumber", fmtShort);

            for (DexScanner.MethodInfo m : scanner.getMethods(localeCtrlDesc)) {
                if (m.isStatic && "Ljava/lang/String;".equals(m.returnDesc)
                        && m.paramDescs.length == 2 && "J".equals(m.paramDescs[0]) && "Z".equals(m.paramDescs[1])
                        && m.usesString(" ") && m.usesString("LOC_ERR")) {
                    ctx.addMethod("LocaleController", "formatYearMont", m.name);
                    break;
                }
            }

            String fastDateFmtDesc = "Lorg/telegram/messenger/time/FastDateFormat;";
            String fmtDay = scanner.findMethodByString(localeCtrlDesc, "formatterDay24H", false, fastDateFmtDesc);
            String fmtDaySec = scanner.findMethodByString(localeCtrlDesc, "formatterDayWithSeconds24H", false, fastDateFmtDesc);
            if (fmtDay == null || fmtDaySec == null) {
                for (DexScanner.MethodInfo m : scanner.getMethods(localeCtrlDesc)) {
                    if (!m.isStatic && m.paramDescs.length == 0 && m.returnDesc.startsWith("L") && !m.returnDesc.startsWith("Ljava/")) {
                        if (fmtDay == null && m.usesString("formatterDay24H")) {
                            fmtDay = m.name;
                            fastDateFmtDesc = m.returnDesc;
                        } else if (fmtDaySec == null && m.usesString("formatterDayWithSeconds24H")) {
                            fmtDaySec = m.name;
                            fastDateFmtDesc = m.returnDesc;
                        }
                    }
                }
            }
            if (fmtDay != null) {
                ctx.addMethod("LocaleController", "getFormatterDay", fmtDay);
            }
            if (fmtDaySec != null) {
                ctx.addMethod("LocaleController", "getFormatterDayWithSeconds", fmtDaySec);
            }
            if ((fmtDay != null || fmtDaySec != null) && !scanner.getMethods(fastDateFmtDesc).isEmpty()) {
                ctx.addClass(ClassNames.FAST_DATE_FORMAT, fastDateFmtDesc);
                String fmtMeth = scanner.findSingleMethod(fastDateFmtDesc, false, "Ljava/lang/String;", "J");
                if (fmtMeth != null) {
                    ctx.addMethod("FastDateFormat", "format", fmtMeth);
                }
            }
        }

        StoriesMappingResolver.resolveStoryItemHolder(ctx, scanner);
        ProfileMappingResolver.resolveProfileActivity(ctx, scanner, msgCtrlDesc);
        ProfileMappingResolver.resolveProfileIdDc(ctx, scanner);
        UiMappingResolver.resolveDialogsActivityProxy(ctx, scanner, baseFragmentDesc, actionBarDesc, chatActDesc);
        resolveDialogCell(ctx, scanner, msgObjDesc);
        UiMappingResolver.resolveMainTabs(ctx, scanner, userConfigDesc);
        StoriesMappingResolver.resolveStoriesController(ctx, scanner);
        StoriesMappingResolver.resolveStoryPostingGuard(ctx, scanner);

        String sharedConfigDesc = MappingContext.findClassByStringsWithFallback(scanner, "Lorg/telegram/messenger/", null, "mainconfig", "saveIncomingPhotos");
        if (sharedConfigDesc != null) {
            ctx.addClass(ClassNames.SHARED_CONFIG, sharedConfigDesc);
            resolveSharedConfigUpdate(ctx, scanner, sharedConfigDesc, launchActDesc);
            resolveSharedConfigProxy(ctx, scanner, sharedConfigDesc);
        }
        resolveLiquidGlass(ctx, scanner, sharedConfigDesc);

        String browserDesc = scanner.findClassByStrings(null, null,
                "com.android.browser.application_id", "android.intent.category.BROWSABLE");
        if (browserDesc != null) {
            ctx.addClass(ClassNames.BROWSER, browserDesc);
            String openUrlMeth = null;
            Map<String, Integer> csVoidCounts = new HashMap<>();
            List<String> csVoidNames = new ArrayList<>();
            for (DexScanner.MethodInfo m : scanner.getMethods(browserDesc)) {
                if (m.isStatic && ("V".equals(m.returnDesc) || "Z".equals(m.returnDesc)) && m.paramDescs.length >= 2
                        && "Landroid/content/Context;".equals(m.paramDescs[0])
                        && ("Ljava/lang/String;".equals(m.paramDescs[1]) || "Landroid/net/Uri;".equals(m.paramDescs[1]))) {
                    csVoidCounts.put(m.name, csVoidCounts.getOrDefault(m.name, 0) + 1);
                    if ("V".equals(m.returnDesc) && m.paramDescs.length == 2 && "Ljava/lang/String;".equals(m.paramDescs[1])) {
                        if ("openUrl".equals(m.name)) {
                            openUrlMeth = m.name;
                            break;
                        }
                        csVoidNames.add(m.name);
                    }
                }
            }
            if (openUrlMeth == null && csVoidNames.size() == 1) {
                openUrlMeth = csVoidNames.get(0);
            } else if (openUrlMeth == null && !csVoidNames.isEmpty()) {
                for (String cand : csVoidNames) {
                    for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                            browserDesc, cand, new String[]{"Landroid/content/Context;", "Ljava/lang/String;"}, browserDesc)) {
                        if (ref.paramDescs.length >= 3
                                && "Landroid/content/Context;".equals(ref.paramDescs[0])
                                && ("Ljava/lang/String;".equals(ref.paramDescs[1]) || "Landroid/net/Uri;".equals(ref.paramDescs[1]))
                                && "Z".equals(ref.paramDescs[2]) && ref.paramDescs.length <= 4) {
                            openUrlMeth = cand;
                            break;
                        }
                    }
                    if (openUrlMeth != null) break;
                }
                if (openUrlMeth == null) {
                    int bestOverloads = 0;
                    for (String cand : csVoidNames) {
                        int cnt = csVoidCounts.getOrDefault(cand, 0);
                        if (cnt > bestOverloads) {
                            bestOverloads = cnt;
                            openUrlMeth = cand;
                        }
                    }
                }
            }
            if (openUrlMeth != null) {
                ctx.addMethod("Browser", "openUrl", openUrlMeth);
            }
        }

        String themeDesc = UiMappingResolver.findTheme(scanner);
        if (themeDesc != null) {
            ctx.addClass(ClassNames.THEME, themeDesc);
            ctx.addField("Theme", "chat_timePaint",
                    scanner.findSingleField(themeDesc, true, "Landroid/text/TextPaint;"));

            String getThemeMethod = null;
            String themeInfoDesc = null;
            for (int pass = 0; pass < 2 && getThemeMethod == null; pass++) {
                for (DexScanner.MethodInfo m : scanner.getMethods(themeDesc)) {
                    if (m.isStatic && m.paramDescs.length == 1
                            && "Ljava/lang/String;".equals(m.paramDescs[0])
                            && (pass == 0
                                    ? m.returnDesc.startsWith("Lorg/telegram/ui/ActionBar/")
                                    : (m.returnDesc.startsWith("L")
                                        && !m.returnDesc.startsWith("Ljava/")
                                        && !m.returnDesc.startsWith("Landroid/")
                                        && "Ljava/lang/Object;".equals(scanner.getSuperClass(m.returnDesc))
                                        && scanner.getFields(m.returnDesc).size() >= 10
                                        && (scanner.findSingleMethod(themeDesc, true, "V", m.returnDesc, "Z", "Z") != null
                                            || scanner.findSingleMethod(themeDesc, true, "V", m.returnDesc, "Z", "I", "Landroid/view/View;") != null)))
                            && m.getInsnsSize() > 0 && m.getInsnsSize() < 30) {
                        getThemeMethod = m.name;
                        themeInfoDesc = m.returnDesc;
                        break;
                    }
                }
            }
            String infoIsDark = null;
            if (getThemeMethod != null && themeInfoDesc != null) {
                ctx.addMethod("Theme", "getTheme", getThemeMethod);
                String applyAnim = scanner.findSingleMethod(themeDesc, true, "V", themeInfoDesc, "Z", "I", "Landroid/view/View;");
                if (applyAnim != null) {
                    ctx.addMethod("Theme", "applyThemeAnimated", applyAnim);
                }
                String applyDirect = scanner.findSingleMethod(themeDesc, true, "V", themeInfoDesc, "Z", "Z");
                if (applyDirect != null) {
                    ctx.addMethod("Theme", "applyTheme", applyDirect);
                }
                if (MappingContext.hasZeroArgMethodNamed(scanner, themeInfoDesc, "isDark")) {
                    infoIsDark = "isDark";
                }
                if (infoIsDark == null) {
                    infoIsDark = scanner.findSingleMethod(themeInfoDesc, false, "Z");
                }
                if (infoIsDark == null) {
                    String[] noArgs = new String[0];
                    for (DexScanner.MethodInfo m : scanner.getMethods(themeDesc)) {
                        if (!m.isStatic || !"Z".equals(m.returnDesc) || m.paramDescs.length != 0 || m.codeOff == 0) continue;
                        if (m.getInsnsSize() <= 25 && !scanner.methodHasOpcode(themeDesc, m.name, noArgs, 0x97, 0xb7, 0xd7, 0xdf)) {
                            for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(themeDesc, m.name, noArgs, themeInfoDesc)) {
                                if ("Z".equals(ref.returnDesc) && ref.paramDescs.length == 0) {
                                    infoIsDark = ref.name;
                                    break;
                                }
                            }
                            if (infoIsDark != null) break;
                        }
                    }
                }
                if (infoIsDark != null) {
                    ctx.addMethod("ThemeInfo", "isDark", infoIsDark);
                }
            }

            String isDark = UiMappingResolver.findIsCurrentThemeDark(scanner, themeDesc, themeInfoDesc, infoIsDark);
            if (isDark != null) {
                ctx.addMethod("Theme", "isCurrentThemeDark", isDark);
            }
        }

        // 5. Signature-based core classes (NotificationCenter, AndroidUtilities, ActionBarMenuOnItemClick)
        String notifCenterDesc = findNotificationCenter(scanner);
        if (notifCenterDesc != null) {
            ctx.addClass(ClassNames.NOTIFICATION_CENTER, notifCenterDesc);
            String notifGetInst = scanner.findSingleMethod(notifCenterDesc, true, notifCenterDesc, "I");
            if (notifGetInst != null) {
                ctx.addMethod("NotificationCenter", "getInstance", notifGetInst);
            }
            String bestPost = null;
            int bestPostSize = -1;
            for (DexScanner.MethodInfo m : scanner.getMethods(notifCenterDesc)) {
                boolean isPostSig = !m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 2
                        && (("I".equals(m.paramDescs[0]) && "[Ljava/lang/Object;".equals(m.paramDescs[1]))
                            || ("[Ljava/lang/Object;".equals(m.paramDescs[0]) && "I".equals(m.paramDescs[1])));
                if (isPostSig) {
                    if ("postNotificationName".equals(m.name)) {
                        bestPost = m.name;
                        break;
                    }
                    int sz = m.getInsnsSize();
                    if (sz > bestPostSize) {
                        bestPostSize = sz;
                        bestPost = m.name;
                    }
                }
            }
            if (bestPost != null) {
                ctx.addMethod("NotificationCenter", "postNotificationName", bestPost);
            }
            if (MappingContext.hasFieldNamed(scanner, notifCenterDesc, "messagesDeleted")) {
                ctx.addField("NotificationCenter", "messagesDeleted", "messagesDeleted");
            } else {
                String mcDesc = ctx.classMap.get(ClassNames.MESSAGES_CONTROLLER) != null
                        ? DexScanner.javaToDesc(ctx.classMap.get(ClassNames.MESSAGES_CONTROLLER))
                        : null;
                String delMeth = ctx.methodMap.get("MessagesController#deleteMessages");
                if (mcDesc != null && delMeth != null) {
                    String lastNotifInt = null;
                    for (DexScanner.FieldInfo rf : scanner.getReadStaticFieldsInMethod(mcDesc, delMeth, null, notifCenterDesc)) {
                        if ("I".equals(rf.typeDesc)) {
                            lastNotifInt = rf.name;
                        }
                    }
                    if (lastNotifInt != null) {
                        ctx.addField("NotificationCenter", "messagesDeleted", lastNotifInt);
                    }
                }
            }
            if (MappingContext.hasFieldNamed(scanner, notifCenterDesc, "tlSchemeParseException")) {
                ctx.addField("NotificationCenter", "tlSchemeParseException", "tlSchemeParseException");
            } else {
                String tlErrField = scanner.findReadStaticFieldBeforeString(
                        DexScanner.javaToDesc(ClassNames.LAUNCH_ACTIVITY),
                        "didReceivedNotification",
                        new String[]{"I", "I", "[Ljava/lang/Object;"},
                        notifCenterDesc, "I", "TL Error");
                if (tlErrField != null) {
                    ctx.addField("NotificationCenter", "tlSchemeParseException", tlErrField);
                }
            }
            if (MappingContext.hasFieldNamed(scanner, notifCenterDesc, "dialogsNeedReload")) {
                ctx.addField("NotificationCenter", "dialogsNeedReload", "dialogsNeedReload");
            } else {
                String mcDesc = ctx.classMap.get(ClassNames.MESSAGES_CONTROLLER) != null
                        ? DexScanner.javaToDesc(ctx.classMap.get(ClassNames.MESSAGES_CONTROLLER))
                        : null;
                String pinDialogMeth = ctx.methodMap.get("MessagesController#pinDialog");
                if (mcDesc != null && pinDialogMeth != null) {
                    String[] pinParams = new String[]{
                            "J", "Z", ctx.resolvedDescOrRaw("org.telegram.tgnet.TLRPC$InputPeer"), "J"
                    };
                    List<DexScanner.FieldInfo> pinReads = scanner.getReadStaticFieldsInMethod(
                            mcDesc, pinDialogMeth, pinParams, notifCenterDesc);
                    if (pinReads.isEmpty()) {
                        pinReads = scanner.getReadStaticFieldsInMethod(
                                mcDesc, pinDialogMeth, null, notifCenterDesc);
                    }
                    for (DexScanner.FieldInfo sf : pinReads) {
                        if ("I".equals(sf.typeDesc)) {
                            ctx.addField("NotificationCenter", "dialogsNeedReload", sf.name);
                            break;
                        }
                    }
                }
            }
        }

        String androidUtilsDesc = findAndroidUtilities(scanner);
        if (androidUtilsDesc != null) {
            ctx.addClass(ClassNames.ANDROID_UTILITIES, androidUtilsDesc);
        }

        String abMenuClickDesc = UiMappingResolver.findActionBarMenuOnItemClick(scanner, actionBarDesc);
        String abMenuClickFieldHint = null;
        String abMenuClickMethodHint = null;
        if (abMenuClickDesc == null && actionBarDesc != null) {
            String[] traced = UiMappingResolver.findActionBarMenuOnItemClickViaMenu(scanner, actionBarDesc);
            if (traced != null) {
                abMenuClickDesc = traced[0];
                abMenuClickFieldHint = traced[1];
                abMenuClickMethodHint = traced[2];
            }
        }
        if (abMenuClickDesc != null) {
            ctx.addClass(ClassNames.ACTION_BAR_MENU_ON_ITEM_CLICK, abMenuClickDesc);
            String onItemClickName = abMenuClickMethodHint != null
                    ? abMenuClickMethodHint
                    : (MappingContext.hasMethodNamed(scanner, abMenuClickDesc, "onItemClick")
                            ? "onItemClick"
                            : scanner.findSingleMethod(abMenuClickDesc, false, "V", "I"));
            if (onItemClickName != null) {
                ctx.addMethod("ActionBar$ActionBarMenuOnItemClick", "onItemClick", onItemClickName);
            }
            if (actionBarDesc != null) {
                String setCb = MappingContext.hasMethodNamed(scanner, actionBarDesc, "setActionBarMenuOnItemClick")
                        ? "setActionBarMenuOnItemClick"
                        : scanner.findSingleMethod(actionBarDesc, false, "V", abMenuClickDesc);
                if (setCb != null) {
                    ctx.addMethod("ActionBar", "setActionBarMenuOnItemClick", setCb);
                }
                String cbField = abMenuClickFieldHint != null
                        ? abMenuClickFieldHint
                        : (MappingContext.hasFieldNamed(scanner, actionBarDesc, "actionBarMenuOnItemClick")
                                ? "actionBarMenuOnItemClick"
                                : scanner.findSingleField(actionBarDesc, false, abMenuClickDesc));
                if (cbField != null) {
                    ctx.addField("ActionBar", "actionBarMenuOnItemClick", cbField);
                }
            }
        }

        String fileLoadOpDesc = findFileLoadOperation(scanner);
        if (fileLoadOpDesc != null) {
            ctx.addClass(ClassNames.FILE_LOAD_OPERATION, fileLoadOpDesc);
            for (DexScanner.MethodInfo m : scanner.getMethods(fileLoadOpDesc)) {
                if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 0 && m.getInsnsSize() > 15 && m.getInsnsSize() < 200) {
                    List<DexScanner.FieldInfo> writes = scanner.getWrittenFieldsInMethod(fileLoadOpDesc, m.name, new String[0], fileLoadOpDesc);
                    int intWrites = 0;
                    for (DexScanner.FieldInfo wf : writes) {
                        if ("I".equals(wf.typeDesc) || "B".equals(wf.typeDesc) || "S".equals(wf.typeDesc)) intWrites++;
                    }
                    if (intWrites >= 4) {
                        ctx.addMethod("FileLoadOperation", "updateParams", m.name);
                        List<String> uniqInts = new ArrayList<>();
                        for (DexScanner.FieldInfo wf : writes) {
                            if (("I".equals(wf.typeDesc) || "B".equals(wf.typeDesc) || "S".equals(wf.typeDesc))
                                    && !uniqInts.contains(wf.name)) {
                                uniqInts.add(wf.name);
                            }
                        }
                        if (uniqInts.size() >= 4) {
                            ctx.addField("FileLoadOperation", "downloadChunkSizeBig", uniqInts.get(0));
                            ctx.addField("FileLoadOperation", "maxDownloadRequests", uniqInts.get(1));
                            ctx.addField("FileLoadOperation", "maxDownloadRequestsBig", uniqInts.get(2));
                            ctx.addField("FileLoadOperation", "maxCdnParts", uniqInts.get(3));
                        }
                        break;
                    }
                }
            }
        }

        resolveFileUploadOperation(ctx, scanner);

        String chatMsgCellDesc = UiMappingResolver.findChatMessageCell(scanner, msgObjDesc);
        if (chatMsgCellDesc != null) {
            ctx.addClass(ClassNames.CHAT_MESSAGE_CELL, chatMsgCellDesc);
            if (msgObjDesc != null) {
                DexScanner.MethodInfo measureTimeMeth = null;
                for (DexScanner.MethodInfo m : scanner.getMethods(chatMsgCellDesc)) {
                    if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 1
                            && msgObjDesc.equals(m.paramDescs[0]) && m.readsFieldNamed("date")) {
                        if ("measureTime".equals(m.name)) {
                            measureTimeMeth = m;
                            break;
                        }
                        if (m.getInsnsSize() > 200
                                && (measureTimeMeth == null || m.getInsnsSize() < measureTimeMeth.getInsnsSize())) {
                            measureTimeMeth = m;
                        }
                    }
                }
                if (measureTimeMeth == null) {
                    // Fallback when TLRPC$Message#date is obfuscated (e.g. Nekogram)
                    for (DexScanner.MethodInfo m : scanner.getMethods(chatMsgCellDesc)) {
                        if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 1
                                && msgObjDesc.equals(m.paramDescs[0])
                                && m.getInsnsSize() > 200 && m.getInsnsSize() < 3500) {
                            boolean writesCs = false;
                            int intWrites = 0;
                            for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(chatMsgCellDesc, m.name, m.paramDescs, chatMsgCellDesc)) {
                                if ("Ljava/lang/CharSequence;".equals(wf.typeDesc)
                                        || "Landroid/text/SpannableStringBuilder;".equals(wf.typeDesc)) {
                                    writesCs = true;
                                } else if ("I".equals(wf.typeDesc)) intWrites++;
                            }
                            if (writesCs && intWrites >= 2) {
                                if (measureTimeMeth == null || m.getInsnsSize() > measureTimeMeth.getInsnsSize()) {
                                    measureTimeMeth = m;
                                }
                            }
                        }
                    }
                }
                if (measureTimeMeth != null) {
                    ctx.addMethod("ChatMessageCell", "measureTime", measureTimeMeth.name);

                    if (themeDesc != null) {
                        Map<String, Integer> paintReads = new HashMap<>();
                        for (DexScanner.FieldInfo rf : scanner.getReadStaticFieldsInMethod(chatMsgCellDesc, measureTimeMeth.name, new String[]{msgObjDesc}, themeDesc)) {
                            if ("Landroid/text/TextPaint;".equals(rf.typeDesc)) {
                                Integer c = paintReads.get(rf.name);
                                paintReads.put(rf.name, c == null ? 1 : c + 1);
                            }
                        }
                        String bestTimePaint = null;
                        int bestPaintCount = 0;
                        for (Map.Entry<String, Integer> pe : paintReads.entrySet()) {
                            if (pe.getValue() > bestPaintCount) {
                                bestPaintCount = pe.getValue();
                                bestTimePaint = pe.getKey();
                            }
                        }
                        if (bestTimePaint != null) {
                            ctx.addField("Theme", "chat_timePaint", bestTimePaint);
                        }
                    }

                    String timeStrField = null;
                    List<String> intWriteSeq = new ArrayList<>();
                    Map<String, Integer> intWriteCounts = new HashMap<>();
                    for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(chatMsgCellDesc, measureTimeMeth.name, new String[]{msgObjDesc}, chatMsgCellDesc)) {
                        if (("Ljava/lang/CharSequence;".equals(wf.typeDesc)
                                || "Landroid/text/SpannableStringBuilder;".equals(wf.typeDesc)) && timeStrField == null) {
                            timeStrField = wf.name;
                        } else if ("I".equals(wf.typeDesc)) {
                            Integer c = intWriteCounts.get(wf.name);
                            intWriteCounts.put(wf.name, c == null ? 1 : c + 1);
                            intWriteSeq.add(wf.name);
                        }
                    }
                    if (timeStrField == null) {
                        for (DexScanner.FieldInfo f : scanner.getFields(chatMsgCellDesc)) {
                            if (!f.isStatic && "currentTimeString".equals(f.name)) {
                                timeStrField = f.name;
                                break;
                            }
                        }
                    }
                    if (timeStrField != null) {
                        ctx.addField("ChatMessageCell", "currentTimeString", timeStrField);
                    }
                    String resolvedTimeWidth = null;
                    int bestTimeWidthWrites = 0;
                    for (String name : intWriteSeq) {
                        int cnt = intWriteCounts.get(name);
                        if (cnt > bestTimeWidthWrites) {
                            bestTimeWidthWrites = cnt;
                            resolvedTimeWidth = name;
                        }
                    }
                    String resolvedTimeTextWidth = null;
                    if (resolvedTimeWidth != null) {
                        int firstIdx = intWriteSeq.indexOf(resolvedTimeWidth);
                        String nextCand = (firstIdx + 1 < intWriteSeq.size() && !resolvedTimeWidth.equals(intWriteSeq.get(firstIdx + 1)))
                                ? intWriteSeq.get(firstIdx + 1) : null;
                        String prevCand = (firstIdx - 1 >= 0 && !resolvedTimeWidth.equals(intWriteSeq.get(firstIdx - 1)))
                                ? intWriteSeq.get(firstIdx - 1) : null;
                        if (nextCand != null && prevCand != null) {
                            int nextCnt = intWriteCounts.get(nextCand);
                            int prevCnt = intWriteCounts.get(prevCand);
                            resolvedTimeTextWidth = (prevCnt >= 2 && nextCnt < 2) ? prevCand : nextCand;
                        } else if (nextCand != null) {
                            resolvedTimeTextWidth = nextCand;
                        } else if (prevCand != null) {
                            resolvedTimeTextWidth = prevCand;
                        }
                    }
                    if (resolvedTimeTextWidth != null) {
                        ctx.addField("ChatMessageCell", "timeTextWidth", resolvedTimeTextWidth);
                    }
                    if (resolvedTimeWidth != null) {
                        ctx.addField("ChatMessageCell", "timeWidth", resolvedTimeWidth);
                    }
                }
            }
            if (msgObjDesc != null) {
                DexScanner.MethodInfo getMsgObjM = null;
                for (DexScanner.MethodInfo m : scanner.getMethods(chatMsgCellDesc)) {
                    if (!m.isStatic && m.paramDescs.length == 0 && msgObjDesc.equals(m.returnDesc)) {
                        if (getMsgObjM == null || m.getInsnsSize() < getMsgObjM.getInsnsSize()) {
                            getMsgObjM = m;
                        }
                    }
                }
                if (getMsgObjM != null) {
                    ctx.addMethod("ChatMessageCell", "getMessageObject", getMsgObjM.name);
                }
                resolveChatMessageCellGroup(ctx, scanner, chatMsgCellDesc, msgObjDesc);
            }
            resolveChatMessageCellMediaOverlays(ctx, scanner, chatMsgCellDesc, msgObjDesc);
            resolveChatMessageCellForwardHeader(ctx, scanner, chatMsgCellDesc, msgObjDesc);
            // Find ChatActivity$ChatMessageCellDelegate implementation on ChatActivity (largest didPressImage)
            boolean resolvedDelegateImpl = false;
            for (int pass = 0; pass < 2 && !resolvedDelegateImpl; pass++) {
                if (chatActDesc != null) {
                    for (DexScanner.FieldInfo f : scanner.getFields(chatActDesc)) {
                        if (f.isStatic || f.typeDesc.startsWith("[") || f.typeDesc.length() <= 2) continue;
                        boolean pkgOk = pass == 0
                                ? (f.typeDesc.startsWith("Lorg/telegram/ui/")
                                   && !f.typeDesc.startsWith("Lorg/telegram/ui/Cells/")
                                   && !f.typeDesc.startsWith("Lorg/telegram/ui/Components/")
                                   && !f.typeDesc.startsWith("Lorg/telegram/ui/ActionBar/"))
                                : (!f.typeDesc.startsWith("Ljava/") && !f.typeDesc.startsWith("Landroid/"));
                        if (!pkgOk) continue;
                        for (DexScanner.MethodInfo m : scanner.getMethods(f.typeDesc)) {
                            if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 4
                                    && chatMsgCellDesc.equals(m.paramDescs[0]) && "F".equals(m.paramDescs[1])
                                    && "F".equals(m.paramDescs[2]) && "Z".equals(m.paramDescs[3])
                                    && m.getInsnsSize() > 500) {
                                ctx.addClass(ClassNames.CHAT_MESSAGE_CELL_DELEGATE, f.typeDesc);
                                ctx.addMethod("ChatActivity$ChatMessageCellDelegate", "didPressImage", m.name);
                                resolvedDelegateImpl = true;
                                break;
                            }
                        }
                        if (resolvedDelegateImpl) break;
                    }
                }
            }
            if (!resolvedDelegateImpl) {
                for (int pass = 0; pass < 2 && !resolvedDelegateImpl; pass++) {
                    for (DexScanner.FieldInfo f : scanner.getFields(chatMsgCellDesc)) {
                        if (f.isStatic || f.typeDesc.startsWith("[") || f.typeDesc.length() <= 2) continue;
                        boolean pkgOk = pass == 0
                                ? (f.typeDesc.startsWith("Lorg/telegram/ui/")
                                   && !f.typeDesc.startsWith("Lorg/telegram/ui/Cells/")
                                   && !f.typeDesc.startsWith("Lorg/telegram/ui/Components/")
                                   && !f.typeDesc.startsWith("Lorg/telegram/ui/ActionBar/"))
                                : (!f.typeDesc.startsWith("Ljava/") && !f.typeDesc.startsWith("Landroid/"));
                        if (!pkgOk) continue;
                        for (DexScanner.MethodInfo m : scanner.getMethods(f.typeDesc)) {
                            if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 4
                                    && chatMsgCellDesc.equals(m.paramDescs[0]) && "F".equals(m.paramDescs[1])
                                    && "F".equals(m.paramDescs[2]) && "Z".equals(m.paramDescs[3])) {
                                ctx.addClass(ClassNames.CHAT_MESSAGE_CELL_DELEGATE, f.typeDesc);
                                ctx.addMethod("ChatActivity$ChatMessageCellDelegate", "didPressImage", m.name);
                                resolvedDelegateImpl = true;
                                break;
                            }
                        }
                        if (resolvedDelegateImpl) break;
                    }
                }
            }
            resolveChatMessageCellBgDrawMethods(ctx, scanner, chatMsgCellDesc);
        }

        // 6. SettingsActivity, SettingCell$Factory, UItem, and legacy DrawerLayoutAdapter
        UiMappingResolver.resolveSettingsClasses(ctx, scanner);
        UiMappingResolver.resolveDrawerClasses(ctx, scanner, launchActDesc);

        // 7. AlertDialog$Builder & OnButtonClickListener
        UiMappingResolver.resolveAlertDialog(ctx, scanner);

        // 8. SQLite classes
        TgnetMappingResolver.resolveSQLite(ctx, scanner);

        // 9. Obfuscated tgnet chat flags & sponsored messages hook
        if (tgnetObfuscated) {
            TgnetMappingResolver.resolveObfuscatedChatFlags(ctx, scanner);
        }
        TgnetMappingResolver.resolveSponsoredMessagesMethod(ctx, scanner, msgCtrlDesc, sponsoredReqDescHint);

        // 10. RecyclerView / LinearLayoutManager, HidePhone targets & R8-obfuscated client native settings
        UiMappingResolver.resolveRecyclerView(ctx, scanner);
        UiMappingResolver.resolveHidePhoneTargets(ctx, scanner);
        UiMappingResolver.resolveSpoilerTargets(ctx, scanner);
        ClientNativeSettingsResolver.resolveClientNativeSettings(ctx, scanner, baseFragmentDesc);

    }

    static void resolveMessageObjectAudio(MappingContext ctx, DexScanner scanner, String msgObjDesc) {
        String docDesc = ctx.resolvedDescOrRaw("org.telegram.tgnet.TLRPC$Document");
        String msgDesc = ctx.resolvedDescOrRaw(ClassNames.MESSAGE);
        String audioAttrDesc = "Lorg/telegram/tgnet/TLRPC$TL_documentAttributeAudio;";
        List<DexScanner.MethodInfo> methods = scanner.getMethods(msgObjDesc);

        DexScanner.MethodInfo musicDoc = null;
        DexScanner.MethodInfo voiceDoc = null;
        // Pass 1: match "audio/flac" (specific to isMusicDocument; avoid 16-insn isVoiceWebDocument using "audio/ogg")
        for (DexScanner.MethodInfo m : methods) {
            if (!m.isStatic || !"Z".equals(m.returnDesc) || m.paramDescs.length != 1) {
                continue;
            }
            String param = m.paramDescs[0];
            if (!docDesc.equals(param)
                    && (param.length() <= 2 || !param.startsWith("L")
                    || param.startsWith("Ljava/") || param.startsWith("Landroid/")
                    || msgDesc.equals(param) || scanner.getFields(param).size() < 8)) {
                continue;
            }
            if (m.usesString("audio/flac")) {
                if (musicDoc == null
                        || (docDesc.equals(param) && !docDesc.equals(musicDoc.paramDescs[0]))
                        || (docDesc.equals(param) == docDesc.equals(musicDoc.paramDescs[0])
                        && m.getInsnsSize() < musicDoc.getInsnsSize())) {
                    musicDoc = m;
                }
            }
        }
        if (musicDoc != null) {
            docDesc = musicDoc.paramDescs[0];
        }

        // Prefer exact unobfuscated "voice" field match, else match static (docDesc)->Z reading the same Z field as musicDoc
        for (DexScanner.MethodInfo m : methods) {
            if (!m.isStatic || !"Z".equals(m.returnDesc) || m.paramDescs.length != 1 || !docDesc.equals(m.paramDescs[0])) {
                continue;
            }
            if (m.readsFieldNamed("voice") && m.checksInstanceOf(audioAttrDesc)) {
                if (voiceDoc == null || m.getInsnsSize() < voiceDoc.getInsnsSize()) voiceDoc = m;
            }
        }
        if (voiceDoc == null && musicDoc != null) {
            Set<String> musicZKeys = new HashSet<>();
            for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                    msgObjDesc, musicDoc.name, musicDoc.paramDescs, null)) {
                if ("Z".equals(rf.typeDesc) && !docDesc.equals(rf.name)) {
                    // Track Z fields read on attribute types; we'll check matching field name+type on attribute class
                    musicZKeys.add(rf.name);
                }
            }
            for (DexScanner.MethodInfo m : methods) {
                if (!m.isStatic || !"Z".equals(m.returnDesc) || m.paramDescs.length != 1
                        || !docDesc.equals(m.paramDescs[0]) || m.name.equals(musicDoc.name)) {
                    continue;
                }
                int sz = m.getInsnsSize();
                if (sz < 15 || sz > 60) continue;
                for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                        msgObjDesc, m.name, m.paramDescs, null)) {
                    if ("Z".equals(rf.typeDesc) && musicZKeys.contains(rf.name)) {
                        if (voiceDoc == null || sz < voiceDoc.getInsnsSize()) {
                            voiceDoc = m;
                        }
                        break;
                    }
                }
            }
        }

        String musicMsg = findSmallestBoolCaller(ctx, scanner, msgObjDesc, methods, true, msgDesc,
                musicDoc != null ? musicDoc.name : null);
        if (musicMsg == null && musicDoc != null) {
            DexScanner.MethodInfo bestMusicMsg = null;
            for (DexScanner.MethodInfo m : methods) {
                if (!m.isStatic || !"Z".equals(m.returnDesc) || m.paramDescs.length != 1) {
                    continue;
                }
                String param = m.paramDescs[0];
                if (!param.startsWith("L") || param.startsWith("Ljava/") || param.startsWith("Landroid/")
                        || docDesc.equals(param)) {
                    continue;
                }
                for (DexScanner.MethodRef mr : scanner.getCalledMethodsInMethod(
                        msgObjDesc, m.name, m.paramDescs, msgObjDesc)) {
                    if (musicDoc.name.equals(mr.name)) {
                        if (bestMusicMsg == null || m.getInsnsSize() < bestMusicMsg.getInsnsSize()) {
                            bestMusicMsg = m;
                        }
                        break;
                    }
                }
            }
            if (bestMusicMsg != null) {
                musicMsg = bestMusicMsg.name;
                msgDesc = bestMusicMsg.paramDescs[0];
            }
        }
        String voiceMsg = findSmallestBoolCaller(ctx, scanner, msgObjDesc, methods, true, msgDesc,
                voiceDoc != null ? voiceDoc.name : null);

        String isMusicName = findSmallestBoolCaller(ctx, scanner, msgObjDesc, methods, false, null, musicMsg);
        if (isMusicName != null) {
            ctx.addMethod("MessageObject", "isMusic", isMusicName);
        }
        String isVoiceName = findSmallestBoolCaller(ctx, scanner, msgObjDesc, methods, false, null, voiceMsg);
        if (isVoiceName != null) {
            ctx.addMethod("MessageObject", "isVoice", isVoiceName);
        }
        String resolvedIsVoice = ctx.methodMap.get("MessageObject#isVoice");
        if (resolvedIsVoice != null || voiceMsg != null) {
            DexScanner.MethodInfo bestVoiceOnce = null;
            for (DexScanner.MethodInfo m : methods) {
                if (m.isStatic || !"Z".equals(m.returnDesc) || m.paramDescs.length != 0
                        || m.getInsnsSize() > 80 || !m.containsConstInt(0x7FFFFFFF)) {
                    continue;
                }
                for (DexScanner.MethodRef mr : scanner.getCalledMethodsInMethod(
                        msgObjDesc, m.name, m.paramDescs, msgObjDesc)) {
                    boolean matchesVoice = (resolvedIsVoice != null && resolvedIsVoice.equals(mr.name))
                            || (voiceMsg != null && voiceMsg.equals(mr.name));
                    if (matchesVoice) {
                        if (bestVoiceOnce == null || m.getInsnsSize() < bestVoiceOnce.getInsnsSize()) {
                            bestVoiceOnce = m;
                        }
                        break;
                    }
                }
            }
            if (bestVoiceOnce != null) {
                ctx.addMethod("MessageObject", "isVoiceOnce", bestVoiceOnce.name);
            }
        }
    }

    static String findSmallestBoolCaller(MappingContext ctx, DexScanner scanner, String classDesc, List<DexScanner.MethodInfo> methods,
                                          boolean isStatic, String singleParamDesc, String targetMethodName) {
        if (targetMethodName == null) return null;
        String[] sig = singleParamDesc != null ? new String[]{singleParamDesc} : new String[0];
        DexScanner.MethodInfo best = null;
        for (DexScanner.MethodInfo m : methods) {
            if (m.isStatic != isStatic || !"Z".equals(m.returnDesc) || !java.util.Arrays.equals(m.paramDescs, sig)) {
                continue;
            }
            for (DexScanner.MethodRef mr : scanner.getCalledMethodsInMethod(classDesc, m.name, sig, classDesc)) {
                if (targetMethodName.equals(mr.name)) {
                    if (best == null || m.getInsnsSize() < best.getInsnsSize()) {
                        best = m;
                    }
                    break;
                }
            }
        }
        return best != null ? best.name : null;
    }

    static void resolveSharedConfigUpdate(
            MappingContext ctx, DexScanner scanner, String sharedConfigDesc, String launchActDesc) {
        String tlAppUpdateDesc = ctx.resolvedDescOrRaw(ClassNames.TL_HELP_APP_UPDATE);
        String appUpdateField = scanner.findSingleField(sharedConfigDesc, true, tlAppUpdateDesc);
        if (appUpdateField != null) {
            ctx.addField("SharedConfig", "pendingAppUpdate", appUpdateField);
        }

        String setVer = null;
        if (MappingContext.hasMethodNamed(scanner, sharedConfigDesc, "setNewAppVersionAvailable")) {
            setVer = "setNewAppVersionAvailable";
        }
        if (setVer == null) {
            setVer = scanner.findSingleMethod(sharedConfigDesc, true, "Z", tlAppUpdateDesc);
        }
        if (setVer == null) {
            setVer = scanner.findSingleMethod(sharedConfigDesc, true, "Z", tlAppUpdateDesc, "Z");
        }
        if (setVer == null && appUpdateField != null) {
            DexScanner.MethodInfo bestVoidSetter = null;
            for (DexScanner.MethodInfo m : scanner.getMethods(sharedConfigDesc)) {
                if (!m.isStatic || !"V".equals(m.returnDesc)
                        || m.paramDescs.length != 1 || !tlAppUpdateDesc.equals(m.paramDescs[0])) {
                    continue;
                }
                for (DexScanner.FieldInfo wf : scanner.getWrittenStaticFieldsInMethod(
                        sharedConfigDesc, m.name, m.paramDescs, sharedConfigDesc)) {
                    if (appUpdateField.equals(wf.name)) {
                        if (bestVoidSetter == null || m.getInsnsSize() < bestVoidSetter.getInsnsSize()) {
                            bestVoidSetter = m;
                        }
                        break;
                    }
                }
            }
            if (bestVoidSetter != null) {
                setVer = bestVoidSetter.name;
            }
        }
        if (setVer != null) {
            ctx.addMethod("SharedConfig", "setNewAppVersionAvailable", setVer);
        }

        if (MappingContext.hasMethodNamed(scanner, sharedConfigDesc, "isAppUpdateAvailable")) {
            ctx.addMethod("SharedConfig", "isAppUpdateAvailable", "isAppUpdateAvailable");
        } else if (appUpdateField != null) {
            for (DexScanner.MethodInfo m : scanner.getMethods(sharedConfigDesc)) {
                if (!m.isStatic || !"Z".equals(m.returnDesc) || m.paramDescs.length != 0) continue;
                for (DexScanner.FieldInfo rf : scanner.getReadStaticFieldsInMethod(sharedConfigDesc, m.name, new String[0], sharedConfigDesc)) {
                    if (appUpdateField.equals(rf.name)) {
                        ctx.addMethod("SharedConfig", "isAppUpdateAvailable", m.name);
                        break;
                    }
                }
            }
        }

        resolveAppUpdateHooks(ctx, scanner, launchActDesc, tlAppUpdateDesc);
    }

    static void resolveSharedConfigProxy(
            MappingContext ctx, DexScanner scanner, String sharedConfigDesc) {
        String proxyInfoDesc = null;
        String addProxyMethod = null;
        String proxyListField = null;
        String currentProxyField = null;

        if (MappingContext.hasClass(scanner, "Lorg/telegram/messenger/SharedConfig$ProxyInfo;")) {
            proxyInfoDesc = "Lorg/telegram/messenger/SharedConfig$ProxyInfo;";
        }

        // Locate SharedConfig.addProxy(ProxyInfo) -> ProxyInfo via unique static T -> T signature
        for (DexScanner.MethodInfo m : scanner.getMethods(sharedConfigDesc)) {
            if (!m.isStatic || m.paramDescs.length != 1) continue;
            String argDesc = m.paramDescs[0];
            if (!argDesc.equals(m.returnDesc) || !argDesc.startsWith("L")) continue;
            if (argDesc.startsWith("Ljava/") || argDesc.startsWith("Landroid/")) continue;
            if (proxyInfoDesc != null && !proxyInfoDesc.equals(argDesc)) continue;

            String curField = scanner.findSingleField(sharedConfigDesc, true, argDesc);
            if (curField == null) continue;

            String listField = null;
            for (DexScanner.FieldInfo rf : scanner.getReadStaticFieldsInMethod(
                    sharedConfigDesc, m.name, m.paramDescs, sharedConfigDesc)) {
                if ("Ljava/util/ArrayList;".equals(rf.typeDesc)
                        || "Ljava/util/concurrent/CopyOnWriteArrayList;".equals(rf.typeDesc)) {
                    listField = rf.name;
                    break;
                }
            }
            if (listField == null && !"addProxy".equals(m.name)) continue;

            proxyInfoDesc = argDesc;
            addProxyMethod = m.name;
            currentProxyField = curField;
            proxyListField = listField;
            if ("addProxy".equals(m.name)) break;
        }

        if (proxyInfoDesc == null) return;
        ctx.addClass(ClassNames.PROXY_INFO, proxyInfoDesc);

        if (addProxyMethod != null) {
            ctx.addMethod("SharedConfig", "addProxy", addProxyMethod);
        }
        if (proxyListField == null && MappingContext.hasFieldNamed(scanner, sharedConfigDesc, "proxyList")) {
            proxyListField = "proxyList";
        }
        if (proxyListField != null) {
            ctx.addField("SharedConfig", "proxyList", proxyListField);
        }
        if (currentProxyField == null && MappingContext.hasFieldNamed(scanner, sharedConfigDesc, "currentProxy")) {
            currentProxyField = "currentProxy";
        }
        if (currentProxyField != null) {
            ctx.addField("SharedConfig", "currentProxy", currentProxyField);
        }

        // Locate SharedConfig.deleteProxy(ProxyInfo) -> void
        String deleteProxyMethod = null;
        if (MappingContext.hasMethodNamed(scanner, sharedConfigDesc, "deleteProxy")) {
            deleteProxyMethod = "deleteProxy";
        } else {
            deleteProxyMethod = scanner.findSingleMethod(sharedConfigDesc, true, "V", proxyInfoDesc);
        }
        if (deleteProxyMethod != null) {
            ctx.addMethod("SharedConfig", "deleteProxy", deleteProxyMethod);
        }

        // Resolve ProxyInfo#checking, available, availableCheckTime
        String availableField = MappingContext.hasFieldNamed(scanner, proxyInfoDesc, "available") ? "available" : null;
        String checkingField = MappingContext.hasFieldNamed(scanner, proxyInfoDesc, "checking") ? "checking" : null;
        String checkTimeField = MappingContext.hasFieldNamed(scanner, proxyInfoDesc, "availableCheckTime")
                ? "availableCheckTime" : null;

        if (availableField == null || checkingField == null || checkTimeField == null) {
            for (DexScanner.MethodInfo m : scanner.getMethods(proxyInfoDesc)) {
                if (!m.isStatic || !proxyInfoDesc.equals(m.returnDesc)
                        || m.paramDescs.length != 2 || !"I".equals(m.paramDescs[0])) {
                    continue;
                }
                for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(
                        proxyInfoDesc, m.name, m.paramDescs, proxyInfoDesc)) {
                    if (availableField == null && "Z".equals(wf.typeDesc)) {
                        availableField = wf.name;
                    } else if (checkTimeField == null && "J".equals(wf.typeDesc)) {
                        checkTimeField = wf.name;
                    }
                }
                if (availableField != null) break;
            }
            if (checkingField == null && availableField != null) {
                for (DexScanner.FieldInfo f : scanner.getFields(proxyInfoDesc)) {
                    if (!f.isStatic && "Z".equals(f.typeDesc) && !availableField.equals(f.name)) {
                        checkingField = f.name;
                        break;
                    }
                }
            }
        }
        if (availableField != null) ctx.addField("ProxyInfo", "available", availableField);
        if (checkingField != null) ctx.addField("ProxyInfo", "checking", checkingField);
        if (checkTimeField != null) ctx.addField("ProxyInfo", "availableCheckTime", checkTimeField);

        // Telegram 13.4+ wraps address/port/secret inside a ProxyData value object parsed from Uri
        for (DexScanner.MethodInfo m : scanner.getMethods(proxyInfoDesc)) {
            if (!"<init>".equals(m.name) || m.paramDescs.length != 1) continue;
            String candidateDataDesc = m.paramDescs[0];
            if (!candidateDataDesc.startsWith("L")
                    || candidateDataDesc.startsWith("Ljava/")
                    || candidateDataDesc.startsWith("Landroid/")) {
                continue;
            }
            String parseUriMethod = scanner.findSingleMethod(
                    candidateDataDesc, true, candidateDataDesc, "Landroid/net/Uri;");
            if (parseUriMethod != null) {
                ctx.addClass(ClassNames.PROXY_DATA, candidateDataDesc);
                ctx.addMethod("ProxyData", "parse", parseUriMethod);
                String dataField = scanner.findSingleField(proxyInfoDesc, false, candidateDataDesc);
                if (dataField != null) {
                    ctx.addField("ProxyInfo", "proxy", dataField);
                }
                break;
            }
        }
    }

    private static void resolveAppUpdateHooks(
            MappingContext ctx, DexScanner scanner, String launchActDesc, String tlAppUpdateDesc) {
        String betaUpdaterDesc = MappingContext.hasClass(scanner, "Lorg/telegram/messenger/BetaUpdater;")
                ? "Lorg/telegram/messenger/BetaUpdater;"
                : scanner.findClassByStrings(null, "Ljava/lang/Object;",
                        "https://telegram.org/dl/android/apk-public-beta.json", "beta", "lastCheck");
        if (betaUpdaterDesc != null) {
            ctx.addClass(ClassNames.BETA_UPDATER, betaUpdaterDesc);
            String instField = scanner.findSingleField(betaUpdaterDesc, true, betaUpdaterDesc);
            if (instField != null) {
                ctx.addField("BetaUpdater", "instance", instField);
            }
            String verCodeField = MappingContext.hasFieldNamed(scanner, betaUpdaterDesc, "versionCode")
                    ? "versionCode"
                    : scanner.findSingleField(betaUpdaterDesc, false, "I");
            if (verCodeField != null) {
                ctx.addField("BetaUpdater", "versionCode", verCodeField);
            }
            String checkForUpdate = MappingContext.hasMethodNamed(scanner, betaUpdaterDesc, "checkForUpdate")
                    ? "checkForUpdate" : null;
            if (checkForUpdate == null) {
                for (DexScanner.MethodInfo m : scanner.getMethods(betaUpdaterDesc)) {
                    if (!m.isStatic && "V".equals(m.returnDesc)
                            && m.usesString("https://telegram.org/dl/android/apk-public-beta.json")) {
                        checkForUpdate = m.name;
                        break;
                    }
                }
            }
            if (checkForUpdate != null) {
                ctx.addMethod("BetaUpdater", "checkForUpdate", checkForUpdate);
            }
            String downloadUpdate = MappingContext.hasMethodNamed(scanner, betaUpdaterDesc, "downloadUpdate")
                    ? "downloadUpdate" : null;
            if (downloadUpdate == null) {
                for (DexScanner.MethodInfo m : scanner.getMethods(betaUpdaterDesc)) {
                    if (m.isStatic || !"V".equals(m.returnDesc)) continue;
                    for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                            betaUpdaterDesc, m.name, m.paramDescs, "Lorg/telegram/ui/web/HttpGetFileTask;")) {
                        downloadUpdate = m.name;
                        break;
                    }
                    if (downloadUpdate != null) break;
                }
            }
            if (downloadUpdate != null) {
                ctx.addMethod("BetaUpdater", "downloadUpdate", downloadUpdate);
            }
        }

        if (launchActDesc == null) return;

        String showUpd = MappingContext.hasMethodNamed(scanner, launchActDesc, "showUpdateActivity")
                ? "showUpdateActivity"
                : scanner.findSingleMethod(launchActDesc, false, "V", "I", tlAppUpdateDesc, "Z");
        if (showUpd != null) {
            ctx.addMethod("LaunchActivity", "showUpdateActivity", showUpd);
        }

        String checkUpd = MappingContext.hasMethodNamed(scanner, launchActDesc, "checkAppUpdate")
                ? "checkAppUpdate" : null;
        if (checkUpd == null) {
            String match = null;
            boolean ambiguous = false;
            for (DexScanner.MethodInfo m : scanner.getMethods(launchActDesc)) {
                if (m.isStatic || !"V".equals(m.returnDesc)) continue;
                if ((m.paramDescs.length != 1 && m.paramDescs.length != 2)
                        || !"Z".equals(m.paramDescs[0])) {
                    continue;
                }
                boolean triggersUpdate = false;
                for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                        launchActDesc, m.name, m.paramDescs, null)) {
                    if ("Lorg/telegram/tgnet/TLRPC$TL_help_getAppUpdate;".equals(ref.ownerDesc)
                            || (betaUpdaterDesc != null && betaUpdaterDesc.equals(ref.ownerDesc))) {
                        triggersUpdate = true;
                        break;
                    }
                }
                if (triggersUpdate) {
                    if (match != null && !match.equals(m.name)) {
                        ambiguous = true;
                        break;
                    }
                    match = m.name;
                }
            }
            if (!ambiguous) {
                checkUpd = match;
            }
        }
        if (checkUpd != null) {
            ctx.addMethod("LaunchActivity", "checkAppUpdate", checkUpd);
        }
    }

    static void resolveLiquidGlass(MappingContext ctx, DexScanner scanner, String sharedConfigDesc) {
        String liteModeDesc = "Lorg/telegram/messenger/LiteMode;";
        if (!MappingContext.hasClass(scanner, liteModeDesc)) {
            liteModeDesc = MappingContext.findClassByStringsWithFallback(
                    scanner, "Lorg/telegram/messenger/", null, "lite_mode6", "lite_mode5");
        }
        if (liteModeDesc == null) {
            return;
        }
        ctx.addClass(ClassNames.LITE_MODE, liteModeDesc);

        String glassEngineDesc = null;
        String getCurrentGlassSettings = null;
        DexScanner.MethodInfo glassCheckMeth = null;

        // Locate LiteMode.onFlagsUpdate(int, int) and follow its call to GlassEngine.getCurrentGlassSettings().
        DexScanner.MethodInfo onFlagsUpdate = null;
        for (DexScanner.MethodInfo m : scanner.getMethods(liteModeDesc)) {
            if (m.isStatic && "V".equals(m.returnDesc)
                    && m.paramDescs.length == 2
                    && "I".equals(m.paramDescs[0]) && "I".equals(m.paramDescs[1])
                    && m.containsConstInt(256) && m.containsConstInt(262144)) {
                onFlagsUpdate = m;
                break;
            }
        }
        if (onFlagsUpdate != null) {
            for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                    liteModeDesc, onFlagsUpdate.name, onFlagsUpdate.paramDescs, null)) {
                if (ref.paramDescs.length != 0 || ref.returnDesc == null || !ref.returnDesc.startsWith("L")) {
                    continue;
                }
                if (liteModeDesc.equals(ref.ownerDesc)
                        || ref.ownerDesc.startsWith("Ljava/")
                        || ref.ownerDesc.startsWith("Landroid/")) {
                    continue;
                }
                DexScanner.MethodInfo targetMeth = findGlassSettingsMethod(scanner, ref.ownerDesc, ref.name);
                if (targetMeth == null) {
                    continue;
                }
                if (targetMeth.containsConstInt(256) && targetMeth.containsConstInt(262144)) {
                    glassEngineDesc = ref.ownerDesc;
                    getCurrentGlassSettings = ref.name;
                    glassCheckMeth = targetMeth;
                    break;
                }
                DexScanner.MethodInfo nestedCheck = findCalledGlassCheckMethod(scanner, ref.ownerDesc, targetMeth);
                if (nestedCheck != null) {
                    glassEngineDesc = ref.ownerDesc;
                    getCurrentGlassSettings = ref.name;
                    glassCheckMeth = nestedCheck;
                    break;
                }
            }
        }

        if (glassEngineDesc == null) {
            final String lmDesc = liteModeDesc;
            glassEngineDesc = scanner.findClassByPredicate(null, (desc, fields, methods) -> {
                for (DexScanner.MethodInfo m : methods) {
                    if (!m.isStatic || m.paramDescs.length != 0 || m.returnDesc == null) continue;
                    if (!"V".equals(m.returnDesc) && !m.returnDesc.startsWith("L")) continue;
                    if (!m.containsConstInt(256) || !m.containsConstInt(262144)) continue;
                    for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(desc, m.name, m.paramDescs, lmDesc)) {
                        if (ref.paramDescs.length == 1 && "I".equals(ref.paramDescs[0]) && "Z".equals(ref.returnDesc)) {
                            return true;
                        }
                    }
                }
                return false;
            });
        }
        if (glassEngineDesc != null) {
            ctx.addClass(ClassNames.GLASS_ENGINE, glassEngineDesc);
        }

        if (glassCheckMeth == null && glassEngineDesc != null) {
            for (DexScanner.MethodInfo m : scanner.getMethods(glassEngineDesc)) {
                if (m.isStatic && m.paramDescs.length == 0 && m.returnDesc != null
                        && ("V".equals(m.returnDesc) || m.returnDesc.startsWith("L"))
                        && m.containsConstInt(256) && m.containsConstInt(262144)) {
                    glassCheckMeth = m;
                    break;
                }
            }
        }

        String liteIsEnabled = null;
        if (glassCheckMeth != null) {
            for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                    glassEngineDesc, glassCheckMeth.name, glassCheckMeth.paramDescs, liteModeDesc)) {
                if (ref.paramDescs.length == 1 && "I".equals(ref.paramDescs[0]) && "Z".equals(ref.returnDesc)) {
                    liteIsEnabled = ref.name;
                    break;
                }
            }
        }
        if (liteIsEnabled == null) {
            for (DexScanner.MethodInfo m : scanner.getMethods(liteModeDesc)) {
                if (m.isStatic && "isEnabled".equals(m.name)
                        && "Z".equals(m.returnDesc) && m.paramDescs.length == 1 && "I".equals(m.paramDescs[0])) {
                    liteIsEnabled = m.name;
                    break;
                }
            }
        }
        if (liteIsEnabled != null) {
            ctx.addMethod("LiteMode", "isEnabled", liteIsEnabled);
        }

        if (glassEngineDesc != null) {
            if (getCurrentGlassSettings == null) {
                for (DexScanner.MethodInfo m : scanner.getMethods(glassEngineDesc)) {
                    if (m.isStatic && m.paramDescs.length == 0
                            && m.returnDesc != null && m.returnDesc.startsWith("L")
                            && "getCurrentGlassSettings".equals(m.name)) {
                        getCurrentGlassSettings = m.name;
                        break;
                    }
                }
            }
            if (getCurrentGlassSettings == null && glassCheckMeth != null
                    && glassCheckMeth.returnDesc != null && glassCheckMeth.returnDesc.startsWith("L")) {
                getCurrentGlassSettings = glassCheckMeth.name;
            }
            if (getCurrentGlassSettings != null) {
                ctx.addMethod("GlassEngine", "getCurrentGlassSettings", getCurrentGlassSettings);
            }
            String genField = scanner.findSingleField(glassEngineDesc, true, "I");
            if (genField != null) {
                ctx.addField("GlassEngine", "glassSettingsGenerationId", genField);
            }
        }

        if (sharedConfigDesc != null) {
            String canBlurChat = null;
            for (DexScanner.MethodInfo m : scanner.getMethods(sharedConfigDesc)) {
                if (m.isStatic && "canBlurChat".equals(m.name)
                        && "Z".equals(m.returnDesc) && m.paramDescs.length == 0) {
                    canBlurChat = m.name;
                    break;
                }
            }
            if (canBlurChat == null && liteIsEnabled != null) {
                DexScanner.MethodInfo chatBlurMeth = null;
                for (DexScanner.MethodInfo m : scanner.getMethods(sharedConfigDesc)) {
                    if (!m.isStatic || !"Z".equals(m.returnDesc) || m.paramDescs.length != 0) continue;
                    if (!m.containsConstInt(256)) continue;
                    boolean callsLiteIsEnabled = false;
                    for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                            sharedConfigDesc, m.name, m.paramDescs, liteModeDesc)) {
                        if (liteIsEnabled.equals(ref.name) && ref.paramDescs.length == 1
                                && "I".equals(ref.paramDescs[0]) && "Z".equals(ref.returnDesc)) {
                            callsLiteIsEnabled = true;
                            break;
                        }
                    }
                    if (callsLiteIsEnabled) {
                        if (chatBlurMeth == null || m.getInsnsSize() < chatBlurMeth.getInsnsSize()) {
                            chatBlurMeth = m;
                        }
                    }
                }
                if (chatBlurMeth != null) {
                    for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                            sharedConfigDesc, chatBlurMeth.name, chatBlurMeth.paramDescs, sharedConfigDesc)) {
                        if (ref.paramDescs.length == 0 && "Z".equals(ref.returnDesc)) {
                            canBlurChat = ref.name;
                            break;
                        }
                    }
                }
            }
            if (canBlurChat != null) {
                ctx.addMethod("SharedConfig", "canBlurChat", canBlurChat);
            }
        }

        String lgeDesc = scanner.findClassByStrings(
                null, null, "refract_intensity", "refract_index", "foreground_color_premultiplied");
        if (lgeDesc != null) {
            ctx.addClass(ClassNames.LIQUID_GLASS_EFFECT, lgeDesc);
            for (DexScanner.MethodInfo m : scanner.getMethods(lgeDesc)) {
                if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 15
                        && "I".equals(m.paramDescs[11]) && "I".equals(m.paramDescs[14])
                        && "F".equals(m.paramDescs[0]) && "F".equals(m.paramDescs[8])
                        && "F".equals(m.paramDescs[9]) && "F".equals(m.paramDescs[10])
                        && "F".equals(m.paramDescs[12]) && "F".equals(m.paramDescs[13])) {
                    ctx.addMethod("LiquidGlassEffect", "update", m.name);
                    break;
                }
            }
        }

        String bbdImplDesc = scanner.findClassByStrings(null, null, "BlurredNode", "BlurredFill");
        if (bbdImplDesc != null) {
            ctx.addClass(ClassNames.BLURRED_BACKGROUND_DRAWABLE_IMPL, bbdImplDesc);
            String implDrawBool = null;
            for (DexScanner.MethodInfo m : scanner.getMethods(bbdImplDesc)) {
                if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length >= 1
                        && "Landroid/graphics/Canvas;".equals(m.paramDescs[0])) {
                    for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                            bbdImplDesc, m.name, m.paramDescs, bbdImplDesc)) {
                        if ("Z".equals(rf.typeDesc)) {
                            implDrawBool = rf.name;
                            break;
                        }
                    }
                    if (implDrawBool != null) break;
                }
            }
            if (implDrawBool != null) {
                ctx.addField("BlurredBackgroundDrawable$ImplRenderNode", "invalidated", implDrawBool);
            }
            String bbdDesc = null;
            for (DexScanner.FieldInfo fi : scanner.getFields(bbdImplDesc)) {
                if (!fi.isStatic && fi.typeDesc != null && fi.typeDesc.startsWith("L")
                        && !fi.typeDesc.startsWith("Landroid/") && !fi.typeDesc.startsWith("Ljava/")
                        && !fi.typeDesc.equals(lgeDesc)) {
                    for (DexScanner.MethodInfo om : scanner.getMethods(fi.typeDesc)) {
                        if ("draw".equals(om.name)) {
                            bbdDesc = fi.typeDesc;
                            break;
                        }
                    }
                    if (bbdDesc != null) break;
                }
            }
            if (bbdDesc != null) {
                ctx.addClass(ClassNames.BLURRED_BACKGROUND_DRAWABLE, bbdDesc);
                String implSuper = scanner.getSuperClass(bbdImplDesc);
                DexScanner.MethodInfo resolveImplMeth = null;
                for (DexScanner.MethodInfo m : scanner.getMethods(bbdDesc)) {
                    if (!m.isStatic && m.paramDescs.length == 0 && implSuper != null && implSuper.equals(m.returnDesc)) {
                        if ("resolveImpl".equals(m.name)) {
                            resolveImplMeth = m;
                            break;
                        }
                        if (resolveImplMeth == null
                                || (m.containsConstInt(33) && !resolveImplMeth.containsConstInt(33))
                                || (m.containsConstInt(33) == resolveImplMeth.containsConstInt(33)
                                && m.getInsnsSize() > resolveImplMeth.getInsnsSize())) {
                            resolveImplMeth = m;
                        }
                    }
                }
                if (resolveImplMeth != null) {
                    ctx.addMethod("BlurredBackgroundDrawable", "resolveImpl", resolveImplMeth.name);
                    for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                            bbdDesc, resolveImplMeth.name, resolveImplMeth.paramDescs, bbdDesc)) {
                        if ("Z".equals(rf.typeDesc)) {
                            ctx.addField("BlurredBackgroundDrawable", "implInvalidated", rf.name);
                            break;
                        }
                    }
                }

                String allowedField = null;
                for (DexScanner.MethodInfo m : scanner.getMethods(bbdDesc)) {
                    if (!m.isStatic && "Z".equals(m.returnDesc) && m.paramDescs.length == 0 && m.containsConstInt(33)) {
                        java.util.Set<String> reads = new java.util.HashSet<>();
                        for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                                bbdDesc, m.name, m.paramDescs, bbdDesc)) {
                            if ("Z".equals(rf.typeDesc)) reads.add(rf.name);
                        }
                        if (reads.size() == 1) {
                            allowedField = reads.iterator().next();
                            break;
                        }
                    }
                }
                if (allowedField == null && resolveImplMeth != null) {
                    java.util.List<String> boolOrder = new java.util.ArrayList<>();
                    java.util.Map<String, Integer> boolCounts = new java.util.HashMap<>();
                    for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                            bbdDesc, resolveImplMeth.name, resolveImplMeth.paramDescs, bbdDesc)) {
                        if ("Z".equals(rf.typeDesc)) {
                            boolOrder.add(rf.name);
                            boolCounts.put(rf.name, boolCounts.getOrDefault(rf.name, 0) + 1);
                        }
                    }
                    String firstBool = boolOrder.isEmpty() ? null : boolOrder.get(0);
                    for (String name : boolOrder) {
                        if (!name.equals(firstBool) && boolCounts.getOrDefault(name, 0) >= 2) {
                            allowedField = name;
                            break;
                        }
                    }
                }
                if (allowedField != null) {
                    ctx.addField("BlurredBackgroundDrawable", "liquidGlassEffectAllowed", allowedField);
                }
            }
        }
        resolveMessageDrawable(ctx, scanner);
        resolveLoggingHooks(ctx, scanner);
    }

    private static void resolveMessageDrawable(MappingContext ctx, DexScanner scanner) {
        String mdDesc = scanner.findClassByPredicate(null, (desc, fields, methods) -> {
            if (fields.size() < 25 || !scanner.isSubclassOf(desc, "Landroid/graphics/drawable/Drawable;")) {
                return false;
            }
            boolean hasPath = false;
            boolean hasMatrix = false;
            boolean hasPaint = false;
            for (DexScanner.FieldInfo fi : fields) {
                if (fi.isStatic) continue;
                if ("Landroid/graphics/Path;".equals(fi.typeDesc)) hasPath = true;
                else if ("Landroid/graphics/Matrix;".equals(fi.typeDesc)) hasMatrix = true;
                else if ("Landroid/graphics/Paint;".equals(fi.typeDesc)) hasPaint = true;
            }
            if (!hasPath || !hasMatrix || !hasPaint) return false;
            for (DexScanner.MethodInfo mi : methods) {
                if (!mi.isStatic && "V".equals(mi.returnDesc) && mi.paramDescs.length == 2
                        && "Landroid/graphics/Canvas;".equals(mi.paramDescs[0])
                        && "Landroid/graphics/Paint;".equals(mi.paramDescs[1])
                        && mi.getInsnsSize() > 150) {
                    return true;
                }
            }
            return false;
        });
        if (mdDesc == null) return;
        ctx.addClass(ClassNames.MESSAGE_DRAWABLE, mdDesc);

        DexScanner.MethodInfo bestDraw = null;
        for (DexScanner.MethodInfo mi : scanner.getMethods(mdDesc)) {
            if (!mi.isStatic && "V".equals(mi.returnDesc) && mi.paramDescs.length == 2
                    && "Landroid/graphics/Canvas;".equals(mi.paramDescs[0])
                    && "Landroid/graphics/Paint;".equals(mi.paramDescs[1])
                    && mi.getInsnsSize() > 150) {
                if (bestDraw == null || "draw".equals(mi.name)
                        || (!"draw".equals(bestDraw.name) && mi.getInsnsSize() > bestDraw.getInsnsSize())) {
                    bestDraw = mi;
                }
            }
        }
        if (bestDraw != null) {
            ctx.addMethod("MessageDrawable", "drawWithPaint", bestDraw.name);
        }

        if (MappingContext.hasFieldNamed(scanner, mdDesc, "alpha")) {
            ctx.addField("MessageDrawable", "alpha", "alpha");
        } else {
            for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                    mdDesc, "setAlpha", new String[]{"I"}, mdDesc)) {
                if ("I".equals(rf.typeDesc)) {
                    ctx.addField("MessageDrawable", "alpha", rf.name);
                    break;
                }
            }
        }

        // MessageDrawable#getPath() -> Path
        for (DexScanner.MethodInfo mi : scanner.getMethods(mdDesc)) {
            if (!mi.isStatic && mi.paramDescs.length == 0
                    && "Landroid/graphics/Path;".equals(mi.returnDesc)) {
                ctx.addMethod("MessageDrawable", "getPath", mi.name);
                if ("getPath".equals(mi.name)) break;
            }
        }

        // MessageDrawable transient per-draw state fields (saved/reset/restored during native shell draw)
        Set<String> ctorWrittenBools = new java.util.HashSet<>();
        Set<String> ctorWrittenInts = new java.util.HashSet<>();
        Set<String> setTopWrittenBools = new java.util.HashSet<>();
        for (DexScanner.MethodInfo mi : scanner.getMethods(mdDesc)) {
            if ("<init>".equals(mi.name)) {
                Map<String, List<DexScanner.FieldInfo>> wf =
                        scanner.getWrittenFieldsGroupedByOwner(mdDesc, mi.name, mi.paramDescs);
                List<DexScanner.FieldInfo> own = wf.get(mdDesc);
                if (own != null) {
                    for (DexScanner.FieldInfo f : own) {
                        if ("Z".equals(f.typeDesc)) ctorWrittenBools.add(f.name);
                        else if ("I".equals(f.typeDesc)) ctorWrittenInts.add(f.name);
                    }
                }
            } else if (!mi.isStatic && "V".equals(mi.returnDesc) && mi.paramDescs.length == 8
                    && "Z".equals(mi.paramDescs[6]) && "Z".equals(mi.paramDescs[7])) {
                Map<String, List<DexScanner.FieldInfo>> wf =
                        scanner.getWrittenFieldsGroupedByOwner(mdDesc, mi.name, mi.paramDescs);
                List<DexScanner.FieldInfo> own = wf.get(mdDesc);
                if (own != null) {
                    for (DexScanner.FieldInfo f : own) {
                        if ("Z".equals(f.typeDesc)) setTopWrittenBools.add(f.name);
                    }
                }
            }
        }

        List<String> genResetBools = new ArrayList<>();
        for (DexScanner.MethodInfo mi : scanner.getMethods(mdDesc)) {
            if (!mi.isStatic && "V".equals(mi.returnDesc) && mi.paramDescs.length == 10
                    && "Landroid/graphics/Path;".equals(mi.paramDescs[0])
                    && "Landroid/graphics/Rect;".equals(mi.paramDescs[1])) {
                for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                        mdDesc, mi.name, mi.paramDescs, mdDesc)) {
                    if ("Z".equals(rf.typeDesc)
                            && !ctorWrittenBools.contains(rf.name)
                            && !setTopWrittenBools.contains(rf.name)
                            && !genResetBools.contains(rf.name)) {
                        genResetBools.add(rf.name);
                    }
                }
                break;
            }
        }
        if (MappingContext.hasFieldNamed(scanner, mdDesc, "drawFullBubble")) {
            ctx.addField("MessageDrawable", "drawFullBubble", "drawFullBubble");
        } else if (genResetBools.size() >= 1) {
            ctx.addField("MessageDrawable", "drawFullBubble", genResetBools.get(0));
        }
        if (MappingContext.hasFieldNamed(scanner, mdDesc, "botButtonsBottom")) {
            ctx.addField("MessageDrawable", "botButtonsBottom", "botButtonsBottom");
        } else if (genResetBools.size() >= 2) {
            ctx.addField("MessageDrawable", "botButtonsBottom", genResetBools.get(1));
        }

        if (MappingContext.hasFieldNamed(scanner, mdDesc, "overrideRoundRadius")) {
            ctx.addField("MessageDrawable", "overrideRoundRadius", "overrideRoundRadius");
        } else if (bestDraw != null) {
            for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                    mdDesc, bestDraw.name, bestDraw.paramDescs, mdDesc)) {
                if ("I".equals(rf.typeDesc) && !ctorWrittenInts.contains(rf.name)) {
                    ctx.addField("MessageDrawable", "overrideRoundRadius", rf.name);
                    break;
                }
            }
        }

        if (MappingContext.hasFieldNamed(scanner, mdDesc, "overrideColor")) {
            ctx.addField("MessageDrawable", "overrideColor", "overrideColor");
        } else {
            String singleIntObj = scanner.findSingleField(mdDesc, false, "Ljava/lang/Integer;");
            if (singleIntObj != null) {
                ctx.addField("MessageDrawable", "overrideColor", singleIntObj);
            }
        }
    }

    private static void resolveChatMessageCellBgDrawMethods(
            MappingContext ctx, DexScanner scanner, String chatMsgCellDesc) {
        String mdDesc = ctx.resolvedDescOrRaw(ClassNames.MESSAGE_DRAWABLE);
        if (chatMsgCellDesc == null || mdDesc == null) return;
        Set<String> bgMethods = new java.util.LinkedHashSet<>();
        for (DexScanner.MethodInfo mi : scanner.getMethods(chatMsgCellDesc)) {
            if (mi.isStatic) continue;
            if ("onDraw".equals(mi.name) || "draw".equals(mi.name) || "dispatchDraw".equals(mi.name)) {
                continue;
            }
            boolean takesCanvas = false;
            for (String pd : mi.paramDescs) {
                if ("Landroid/graphics/Canvas;".equals(pd)) {
                    takesCanvas = true;
                    break;
                }
            }
            if (!takesCanvas) continue;
            // Exclude drawInternal(Canvas) / full content draw methods that render message text
            boolean drawsTextLayout = false;
            for (DexScanner.MethodRef lref : scanner.getCalledMethodsInMethod(
                    chatMsgCellDesc, mi.name, mi.paramDescs, "Landroid/text/Layout;")) {
                if ("draw".equals(lref.name)) {
                    drawsTextLayout = true;
                    break;
                }
            }
            if (drawsTextLayout) continue;
            for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                    chatMsgCellDesc, mi.name, mi.paramDescs, mdDesc)) {
                boolean refTakesCanvas = false;
                for (String rpd : ref.paramDescs) {
                    if ("Landroid/graphics/Canvas;".equals(rpd)) {
                        refTakesCanvas = true;
                        break;
                    }
                }
                if (refTakesCanvas) {
                    bgMethods.add(mi.name);
                    break;
                }
            }
        }
        if (!bgMethods.isEmpty()) {
            ctx.addMethod("ChatMessageCell", "bgDrawMethods", String.join(",", bgMethods));
        }
    }

    private static DexScanner.MethodInfo findGlassSettingsMethod(
            DexScanner scanner, String classDesc, String methodName) {
        for (DexScanner.MethodInfo m : scanner.getMethods(classDesc)) {
            if (m.isStatic && methodName.equals(m.name) && m.paramDescs.length == 0
                    && m.returnDesc != null && m.returnDesc.startsWith("L")) {
                return m;
            }
        }
        return null;
    }

    private static DexScanner.MethodInfo findCalledGlassCheckMethod(
            DexScanner scanner, String classDesc, DexScanner.MethodInfo caller) {
        for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                classDesc, caller.name, caller.paramDescs, classDesc)) {
            if (ref.paramDescs.length != 0 || !"V".equals(ref.returnDesc)) continue;
            for (DexScanner.MethodInfo m : scanner.getMethods(classDesc)) {
                if (m.isStatic && ref.name.equals(m.name) && m.paramDescs.length == 0
                        && "V".equals(m.returnDesc)
                        && m.containsConstInt(256) && m.containsConstInt(262144)) {
                    return m;
                }
            }
        }
        return null;
    }


    static void resolveSendMessagesHelper(MappingContext ctx, DexScanner scanner, String baseControllerDesc) {
        DexScanner.ClassPredicate smhPred = (desc, fields, methods) -> {
            if (methods.size() < 80) return false;
            for (DexScanner.MethodInfo m : methods) {
                if (!m.isStatic && "I".equals(m.returnDesc) && m.paramDescs.length >= 6
                        && "Ljava/util/ArrayList;".equals(m.paramDescs[0]) && "J".equals(m.paramDescs[1])
                        && "Z".equals(m.paramDescs[2]) && "Z".equals(m.paramDescs[3])) {
                    return true;
                }
            }
            return false;
        };
        String smhDesc = scanner.findClassByPredicate(null, smhPred);
        if (smhDesc == null) return;

        ctx.addClass(ClassNames.SEND_MESSAGES_HELPER, smhDesc);
        String getInst = scanner.findSingleMethod(smhDesc, true, smhDesc, "I");
        if (getInst != null) ctx.addMethod("SendMessagesHelper", "getInstance", getInst);

        DexScanner.MethodInfo fwdMethod = null;
        DexScanner.MethodInfo fwdNoQuoteMethod = null;
        DexScanner.MethodInfo sendParamsMethod = null;
        DexScanner.MethodInfo prepPhoto = null;
        DexScanner.MethodInfo prepDoc = null;
        DexScanner.MethodInfo prepMedia = null;
        String accInstDesc = null;

        String tlMsgDesc = ctx.resolvedDescOrRaw(ClassNames.MESSAGE);
        String msgGroupedField = ctx.fieldMap.get("TLRPC$Message#grouped_id");
        String msgMediaField = ctx.fieldMap.get("TLRPC$Message#media");

        for (DexScanner.MethodInfo m : scanner.getMethods(smhDesc)) {
            if (!m.isStatic && "I".equals(m.returnDesc) && m.paramDescs.length >= 6
                    && "Ljava/util/ArrayList;".equals(m.paramDescs[0]) && "J".equals(m.paramDescs[1])
                    && "Z".equals(m.paramDescs[2]) && "Z".equals(m.paramDescs[3])) {
                if (fwdMethod == null || m.getInsnsSize() > fwdMethod.getInsnsSize()) {
                    fwdMethod = m;
                }
            } else if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 2
                    && "Ljava/util/ArrayList;".equals(m.paramDescs[0]) && "J".equals(m.paramDescs[1])
                    && m.getInsnsSize() > 100
                    && (m.readsFieldNamed("grouped_id") || m.readsFieldNamed("media")
                        || readsMessageField(scanner, smhDesc, m, tlMsgDesc, msgGroupedField, msgMediaField))) {
                if (fwdNoQuoteMethod == null || m.getInsnsSize() > fwdNoQuoteMethod.getInsnsSize()) {
                    fwdNoQuoteMethod = m;
                }
            } else if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 1
                    && m.paramDescs[0].startsWith("L")
                    && !m.paramDescs[0].startsWith("Ljava/") && !m.paramDescs[0].startsWith("Landroid/")
                    && !m.paramDescs[0].startsWith("[") && m.getInsnsSize() > 400) {
                if (sendParamsMethod == null || m.getInsnsSize() > sendParamsMethod.getInsnsSize()) {
                    sendParamsMethod = m;
                }
            } else if (m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length >= 18
                    && "Ljava/lang/String;".equals(m.paramDescs[1])
                    && "Ljava/lang/String;".equals(m.paramDescs[2])
                    && "Landroid/net/Uri;".equals(m.paramDescs[3])
                    && "J".equals(m.paramDescs[4])) {
                if (prepPhoto == null || m.paramDescs.length > prepPhoto.paramDescs.length) {
                    prepPhoto = m;
                    accInstDesc = m.paramDescs[0];
                }
            } else if (m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length >= 12
                    && "Ljava/lang/String;".equals(m.paramDescs[1])
                    && "Ljava/lang/String;".equals(m.paramDescs[2])
                    && "Landroid/net/Uri;".equals(m.paramDescs[3])
                    && "Ljava/lang/String;".equals(m.paramDescs[4])
                    && "Ljava/lang/String;".equals(m.paramDescs[5])
                    && "J".equals(m.paramDescs[6])) {
                prepDoc = m;
            } else if (m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length >= 20
                    && "Ljava/util/ArrayList;".equals(m.paramDescs[1])
                    && "J".equals(m.paramDescs[2])) {
                prepMedia = m;
            }
        }

        if (fwdMethod != null) ctx.addMethod("SendMessagesHelper", "sendMessageForward", fwdMethod.name);
        if (fwdNoQuoteMethod != null) ctx.addMethod("SendMessagesHelper", "processForwardFromMyName", fwdNoQuoteMethod.name);
        if (prepPhoto != null) ctx.addMethod("SendMessagesHelper", "prepareSendingPhoto", prepPhoto.name);
        if (prepDoc != null) ctx.addMethod("SendMessagesHelper", "prepareSendingDocument", prepDoc.name);
        if (prepMedia != null) ctx.addMethod("SendMessagesHelper", "prepareSendingMedia", prepMedia.name);

        String tlEditDesc = ctx.resolvedDescOrRaw("org.telegram.tgnet.TLRPC$TL_messages_editMessage");
        String tlEditMsgField = "message";
        if (!MappingContext.hasFieldNamed(scanner, tlEditDesc, "message")) {
            String singleStr = scanner.findSingleField(tlEditDesc, false, "Ljava/lang/String;");
            if (singleStr != null) {
                tlEditMsgField = singleStr;
            }
        }
        DexScanner.MethodInfo editMsgMethod = null;
        for (DexScanner.MethodInfo m : scanner.getMethods(smhDesc)) {
            if (!m.isStatic && m.getInsnsSize() > 100) {
                for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(smhDesc, m.name, m.paramDescs, tlEditDesc)) {
                    if (tlEditMsgField.equals(wf.name) && "Ljava/lang/String;".equals(wf.typeDesc)) {
                        if (editMsgMethod == null || m.getInsnsSize() > editMsgMethod.getInsnsSize()) {
                            editMsgMethod = m;
                        }
                        break;
                    }
                }
            }
        }
        if (editMsgMethod != null) ctx.addMethod("SendMessagesHelper", "editMessage", editMsgMethod.name);

        if (accInstDesc != null) {
            ctx.addClass(ClassNames.ACCOUNT_INSTANCE, accInstDesc);
            String accGetInst = scanner.findSingleMethod(accInstDesc, true, accInstDesc, "I");
            if (accGetInst != null) ctx.addMethod("AccountInstance", "getInstance", accGetInst);
        }

        if (sendParamsMethod != null) {
            ctx.addMethod("SendMessagesHelper", "sendMessageParams", sendParamsMethod.name);
            String paramsDesc = sendParamsMethod.paramDescs[0];
            ctx.addClass(ClassNames.SEND_MESSAGE_PARAMS, paramsDesc);
            String msgMediaDesc = ctx.resolvedDescOrRaw(ClassNames.TLRPC_MESSAGE_MEDIA);
            String userDesc = ctx.resolvedDescOrRaw(ClassNames.TLRPC_USER);
            String tlDocDesc = ctx.resolvedDescOrRaw(ClassNames.TLRPC_TL_DOCUMENT);
            String docBaseDesc = ctx.resolvedDescOrRaw(ClassNames.TLRPC_DOCUMENT);
            DexScanner.MethodInfo masterFactory = null;
            for (DexScanner.MethodInfo pm : scanner.getMethods(paramsDesc)) {
                if (pm.isStatic && paramsDesc.equals(pm.returnDesc) && pm.paramDescs.length >= 8) {
                    if (pm.paramDescs.length >= 20 && (masterFactory == null || pm.paramDescs.length > masterFactory.paramDescs.length)) {
                        masterFactory = pm;
                    }
                    if ("Ljava/lang/String;".equals(pm.paramDescs[0]) && "J".equals(pm.paramDescs[1]) && pm.paramDescs.length <= 16) {
                        ctx.addMethod("SendMessageParams", "ofText", pm.name);
                    } else if ((msgMediaDesc.equals(pm.paramDescs[0]) || "Lorg/telegram/tgnet/TLRPC$MessageMedia;".equals(pm.paramDescs[0]))
                            && "J".equals(pm.paramDescs[1])) {
                        ctx.addMethod("SendMessageParams", "ofMedia", pm.name);
                    } else if ((userDesc.equals(pm.paramDescs[0]) || "Lorg/telegram/tgnet/TLRPC$User;".equals(pm.paramDescs[0]))
                            && "J".equals(pm.paramDescs[1])) {
                        ctx.addMethod("SendMessageParams", "ofUser", pm.name);
                    } else if ((tlDocDesc.equals(pm.paramDescs[0]) || docBaseDesc.equals(pm.paramDescs[0])
                            || "Lorg/telegram/tgnet/TLRPC$TL_document;".equals(pm.paramDescs[0]))
                            && pm.paramDescs.length >= 15) {
                        ctx.addMethod("SendMessageParams", "ofDocument", pm.name);
                    }
                }
            }
            if (masterFactory != null) {
                String msgObjDesc = ctx.classMap.get(ClassNames.MESSAGE_OBJECT) != null
                        ? DexScanner.javaToDesc(ctx.classMap.get(ClassNames.MESSAGE_OBJECT))
                        : null;
                List<String> writtenStrs = new ArrayList<>();
                List<String> writtenMsgObjs = new ArrayList<>();
                for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(paramsDesc, masterFactory.name, masterFactory.paramDescs, paramsDesc)) {
                    if ("Ljava/lang/String;".equals(wf.typeDesc) && !writtenStrs.contains(wf.name)) {
                        writtenStrs.add(wf.name);
                    } else if (msgObjDesc != null && msgObjDesc.equals(wf.typeDesc) && !writtenMsgObjs.contains(wf.name)) {
                        writtenMsgObjs.add(wf.name);
                    }
                }
                if (writtenStrs.size() >= 1) ctx.addField("SendMessageParams", "message", writtenStrs.get(0));
                if (writtenStrs.size() >= 2) ctx.addField("SendMessageParams", "caption", writtenStrs.get(1));
                if (writtenMsgObjs.size() >= 3) ctx.addField("SendMessageParams", "editingMessageObject", writtenMsgObjs.get(2));
            }
            String monoForumField = MappingContext.hasFieldNamed(scanner, paramsDesc, "monoForumPeer")
                    ? "monoForumPeer"
                    : resolveUniqueWrittenLongField(scanner, smhDesc, fwdMethod, paramsDesc);
            if (monoForumField != null) {
                ctx.addField("SendMessageParams", "monoForumPeer", monoForumField);
            }
        }

        String smiDesc = null;
        if (prepPhoto != null) {
            for (Map.Entry<String, List<DexScanner.FieldInfo>> e :
                    scanner.getWrittenFieldsGroupedByOwner(smhDesc, prepPhoto.name, prepPhoto.paramDescs).entrySet()) {
                String owner = e.getKey();
                if (owner.equals(smhDesc) || owner.startsWith("Ljava/") || owner.startsWith("Landroid/")) continue;
                int strs = 0, lists = 0;
                for (DexScanner.FieldInfo f : e.getValue()) {
                    if ("Ljava/lang/String;".equals(f.typeDesc)) strs++;
                    else if ("Ljava/util/ArrayList;".equals(f.typeDesc)) lists++;
                }
                if (strs >= 2 && lists >= 1) {
                    smiDesc = owner;
                    break;
                }
            }
        }
        if (smiDesc != null) {
            ctx.addClass(ClassNames.SENDING_MEDIA_INFO, smiDesc);
            if (prepPhoto != null) {
                List<String> writtenStrs = new ArrayList<>();
                String firstList = null;
                for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(smhDesc, prepPhoto.name, prepPhoto.paramDescs, smiDesc)) {
                    if ("Ljava/lang/String;".equals(wf.typeDesc)) {
                        writtenStrs.add(wf.name);
                    } else if ("Ljava/util/ArrayList;".equals(wf.typeDesc) && firstList == null) {
                        firstList = wf.name;
                    }
                }
                if (writtenStrs.size() >= 1) ctx.addField("SendingMediaInfo", "path", writtenStrs.get(0));
                if (writtenStrs.size() >= 2) ctx.addField("SendingMediaInfo", "originalPath", writtenStrs.get(1));
                if (writtenStrs.size() >= 3) ctx.addField("SendingMediaInfo", "caption", writtenStrs.get(2));
                if (firstList != null) ctx.addField("SendingMediaInfo", "entities", firstList);
            }
            String isVideoField = null;
            for (DexScanner.FieldInfo f : scanner.getFields(smiDesc)) {
                if (!f.isStatic && "Z".equals(f.typeDesc) && "isVideo".equals(f.name)) {
                    isVideoField = f.name;
                    break;
                }
            }
            if (isVideoField == null) {
                int bestZCount = 0;
                boolean bestIsStatic = false;
                for (DexScanner.MethodInfo m : scanner.getMethods(smhDesc)) {
                    List<String> writtenZs = new ArrayList<>();
                    for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(smhDesc, m.name, m.paramDescs, smiDesc)) {
                        if (!wf.isStatic && "Z".equals(wf.typeDesc) && !writtenZs.contains(wf.name)) {
                            writtenZs.add(wf.name);
                        }
                    }
                    if (writtenZs.size() >= 2 && (writtenZs.size() > bestZCount || (writtenZs.size() == bestZCount && m.isStatic && !bestIsStatic))) {
                        bestZCount = writtenZs.size();
                        bestIsStatic = m.isStatic;
                        isVideoField = writtenZs.get(0);
                    }
                }
            }
            if (isVideoField != null) {
                ctx.addField("SendingMediaInfo", "isVideo", isVideoField);
            }
        }

        resolvePlusForwardHelper(ctx, scanner, baseControllerDesc);
    }

    /**
     * Resolves Plus Messenger's custom {@code ShareAlert} copy-forward helper subclassing
     * {@code BaseController} (e.g., {@code Lsm/h;} on 13.2.2.2) and its
     * {@code processForwardFromMyName} entry point.
     */
    private static void resolvePlusForwardHelper(
            MappingContext ctx, DexScanner scanner, String baseControllerDesc) {
        ClientManager.Client current = ClientManager.getCurrent();
        if (current != null && current != ClientManager.Client.TelegramPlus) {
            return;
        }
        final String[] plusHelperMethod = new String[1];
        String plusHelperDesc = scanner.findClassByPredicate(null, baseControllerDesc, (cls, flds, mths) -> {
            DexScanner.MethodInfo best = null;
            for (DexScanner.MethodInfo m : mths) {
                if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 5
                        && "Ljava/util/ArrayList;".equals(m.paramDescs[0])
                        && "J".equals(m.paramDescs[1])
                        && "Z".equals(m.paramDescs[2])
                        && "I".equals(m.paramDescs[3])
                        && m.paramDescs[4].startsWith("L")
                        && m.getInsnsSize() > 200
                        && m.readsFieldNamed("grouped_id")
                        && m.readsFieldNamed("media")
                        && m.usesString("groupId")) {
                    if (best == null || m.getInsnsSize() > best.getInsnsSize()) {
                        best = m;
                    }
                }
            }
            if (best != null) {
                plusHelperMethod[0] = best.name;
                return true;
            }
            return false;
        });
        if (plusHelperDesc != null && plusHelperMethod[0] != null) {
            ctx.addClass(ClassNames.PLUS_FORWARD_HELPER, plusHelperDesc);
            ctx.addMethod("PlusForwardHelper", "processForwardFromMyName", plusHelperMethod[0]);
        }
    }

    static String findNotificationCenter(DexScanner scanner) {
        DexScanner.ClassPredicate pred = (desc, fields, methods) -> {
            int staticInts = 0;
            for (DexScanner.FieldInfo f : fields) {
                if (f.isStatic && "I".equals(f.typeDesc)) staticInts++;
            }
            if (staticInts < 100) return false;
            for (DexScanner.MethodInfo m : methods) {
                if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 2
                        && (("I".equals(m.paramDescs[0]) && "[Ljava/lang/Object;".equals(m.paramDescs[1]))
                            || ("[Ljava/lang/Object;".equals(m.paramDescs[0]) && "I".equals(m.paramDescs[1])))) {
                    return true;
                }
            }
            return false;
        };
        String found = scanner.findClassByPredicate("Lorg/telegram/messenger/", pred);
        return found != null ? found : scanner.findClassByPredicate(null, pred);
    }

    static String findAndroidUtilities(DexScanner scanner) {
        DexScanner.ClassPredicate strictPred = (desc, fields, methods) -> {
            if (methods.size() < 150) return false;
            boolean hasDp = false;
            boolean hasRun = false;
            int staticCnt = 0;
            for (DexScanner.MethodInfo m : methods) {
                if (m.isStatic) staticCnt++;
                if (m.isStatic && "I".equals(m.returnDesc) && m.paramDescs.length == 1 && "F".equals(m.paramDescs[0])) {
                    hasDp = true;
                }
                if (m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 1 && "Ljava/lang/Runnable;".equals(m.paramDescs[0])) {
                    hasRun = true;
                }
            }
            return hasDp && hasRun && staticCnt * 10 >= methods.size() * 9;
        };
        String best = scanner.findClassByPredicate("Lorg/telegram/messenger/", strictPred);
        if (best != null) return best;
        best = scanner.findClassByPredicate(null, strictPred);
        if (best != null) return best;
        DexScanner.ClassPredicate relaxedPred = (desc, fields, methods) -> {
            if (methods.size() < 150) return false;
            boolean hasDp = false;
            boolean hasRun = false;
            for (DexScanner.MethodInfo m : methods) {
                if (m.isStatic && "I".equals(m.returnDesc) && m.paramDescs.length == 1 && "F".equals(m.paramDescs[0])) {
                    hasDp = true;
                }
                if (m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 1 && "Ljava/lang/Runnable;".equals(m.paramDescs[0])) {
                    hasRun = true;
                }
                if (hasDp && hasRun) return true;
            }
            return false;
        };
        best = scanner.findClassByPredicate("Lorg/telegram/messenger/", relaxedPred);
        return best != null ? best : scanner.findClassByPredicate(null, relaxedPred);
    }


    static void resolveFileUploadOperation(MappingContext ctx, DexScanner scanner) {
        String fuoDesc = MappingContext.findClassByStringsWithFallback(scanner, "Lorg/telegram/messenger/", null, "_uploaded", "_size");
        if (fuoDesc == null) return;

        ctx.addClass(ClassNames.FILE_UPLOAD_OPERATION, fuoDesc);

        String calcMethod = null;
        String startMethod = null;
        String[] initParams = null;
        String uploadChunkField = null;

        for (DexScanner.MethodInfo m : scanner.getMethods(fuoDesc)) {
            if (!m.isStatic && "<init>".equals(m.name) && m.paramDescs.length == 5) {
                initParams = m.paramDescs;
                continue;
            }
            if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 0) {
                int insns = m.getInsnsSize();
                if (calcMethod == null && insns >= 40 && insns <= 80) {
                    List<String> intReads = new ArrayList<>();
                    for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(fuoDesc, m.name, m.paramDescs, fuoDesc)) {
                        if ("I".equals(rf.typeDesc)) {
                            intReads.add(rf.name);
                        }
                    }
                    if (intReads.size() >= 2) {
                        boolean allSame = true;
                        for (int i = 1; i < intReads.size(); i++) {
                            if (!intReads.get(0).equals(intReads.get(i))) {
                                allSame = false;
                                break;
                            }
                        }
                        if (allSame) {
                            calcMethod = m.name;
                            uploadChunkField = intReads.get(0);
                        }
                    }
                } else if (startMethod == null && insns > 400) {
                    startMethod = m.name;
                }
            }
        }

        if (calcMethod != null) {
            ctx.addMethod("FileUploadOperation", "calcTotalPartsCount", calcMethod);
        }

        String readBufferField = null;
        String maxReqField = null;
        String uploadConnField = null;

        if (startMethod != null) {
            List<DexScanner.FieldInfo> uniqNums = new ArrayList<>();
            Set<String> seenNums = new HashSet<>();
            for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(fuoDesc, startMethod, new String[0], fuoDesc)) {
                if ("[B".equals(wf.typeDesc) && readBufferField == null) {
                    readBufferField = wf.name;
                } else if (("I".equals(wf.typeDesc) || "B".equals(wf.typeDesc) || "S".equals(wf.typeDesc))
                        && seenNums.add(wf.name)) {
                    uniqNums.add(wf);
                }
            }
            for (DexScanner.FieldInfo f : uniqNums) {
                if (f.name.equals(uploadChunkField)) continue;
                if (maxReqField == null) {
                    if ("I".equals(f.typeDesc)) {
                        maxReqField = f.name;
                    }
                } else if (uploadConnField == null) {
                    // R8 narrows uploadConnectionsCount (values 4/8) to byte on Telegram 13.4+ clients.
                    uploadConnField = f.name;
                    break;
                }
            }
        }

        String reqPerConnField = null;
        if (initParams != null) {
            for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(fuoDesc, "<init>", initParams, fuoDesc)) {
                if ("[I".equals(wf.typeDesc)) {
                    reqPerConnField = wf.name;
                    break;
                }
            }
        }

        if (readBufferField != null) ctx.addField("FileUploadOperation", "readBuffer", readBufferField);
        if (uploadChunkField != null) ctx.addField("FileUploadOperation", "uploadChunkSize", uploadChunkField);
        if (maxReqField != null) ctx.addField("FileUploadOperation", "maxRequestsCount", maxReqField);
        if (uploadConnField != null) ctx.addField("FileUploadOperation", "uploadConnectionsCount", uploadConnField);
        if (reqPerConnField != null) ctx.addField("FileUploadOperation", "uploadRequestsPerConnection", reqPerConnField);
    }

    static String findFileLoadOperation(DexScanner scanner) {
        DexScanner.ClassPredicate pred = (desc, fields, methods) -> {
            if (methods.size() < 20) return false;
            int ints = 0, files = 0;
            for (DexScanner.FieldInfo f : fields) {
                if (!f.isStatic) {
                    if ("I".equals(f.typeDesc)) ints++;
                    else if ("Ljava/io/File;".equals(f.typeDesc)) files++;
                }
            }
            return ints >= 15 && files >= 4;
        };
        return scanner.findClassByPredicate(null, pred);
    }

    private static void resolveBlockedPeersField(MappingContext ctx, DexScanner scanner, String msgCtrlDesc) {
        if (msgCtrlDesc == null) return;
        if (MappingContext.hasFieldNamed(scanner, msgCtrlDesc, "blockePeers")) {
            ctx.addField("MessagesController", "blockePeers", "blockePeers");
            return;
        }
        final String LSIA = "Lorg/telegram/messenger/support/LongSparseIntArray;";
        for (DexScanner.MethodInfo m : scanner.getMethods(msgCtrlDesc)) {
            if (m.isStatic || !"V".equals(m.returnDesc) || m.paramDescs.length != 1 || !"J".equals(m.paramDescs[0])) {
                continue;
            }
            List<DexScanner.FieldInfo> reads = scanner.getReadInstanceFieldsInMethod(
                    msgCtrlDesc, m.name, m.paramDescs, msgCtrlDesc);
            String lsiaField = null;
            int lsiaCount = 0;
            for (DexScanner.FieldInfo rf : reads) {
                if (LSIA.equals(rf.typeDesc)) {
                    if (!rf.name.equals(lsiaField)) {
                        lsiaField = rf.name;
                        lsiaCount++;
                    }
                }
            }
            if (lsiaCount != 1 || lsiaField == null) continue;
            List<DexScanner.MethodRef> blockCalls = scanner.getCalledMethodsInMethod(
                    msgCtrlDesc, m.name, m.paramDescs, "Lorg/telegram/tgnet/TLRPC$TL_contacts_block;");
            if (!blockCalls.isEmpty()) {
                ctx.addField("MessagesController", "blockePeers", lsiaField);
                return;
            }
        }
    }

    private static void resolveTranslateController(
            MappingContext ctx,
            DexScanner scanner,
            String baseControllerDesc,
            String msgObjDesc,
            String userConfigDesc) {
        String tcDesc = MappingContext.findClassByStringsWithFallback(
                scanner, "Lorg/telegram/messenger/", baseControllerDesc, "translating_dialog_languages2");
        if (tcDesc == null) {
            tcDesc = MappingContext.findClassByStringsWithFallback(
                    scanner, "Lorg/telegram/messenger/", baseControllerDesc, "translating_dialog_languages");
        }
        if (tcDesc == null) return;
        ctx.addClass(ClassNames.TRANSLATE_CONTROLLER, tcDesc);

        String isChatEnabled = MappingContext.hasZeroArgMethodNamed(scanner, tcDesc, "isChatTranslateEnabled")
                ? "isChatTranslateEnabled"
                : null;
        if (isChatEnabled == null) {
            for (DexScanner.MethodInfo m : scanner.getMethods(tcDesc)) {
                if (!m.isStatic && "Z".equals(m.returnDesc) && m.paramDescs.length == 0
                        && m.usesString("translate_chat_button")) {
                    isChatEnabled = m.name;
                    break;
                }
            }
        }
        if (isChatEnabled != null) {
            ctx.addMethod("TranslateController", "isChatTranslateEnabled", isChatEnabled);
        }

        String isPremiumMethod = ctx.methodMap.get("UserConfig#isPremium");
        String feat0 = null;
        String feat1 = null;
        for (DexScanner.MethodInfo m : scanner.getMethods(tcDesc)) {
            if (m.isStatic || !"Z".equals(m.returnDesc)) continue;
            if (m.paramDescs.length == 0) {
                if ("isFeatureAvailable".equals(m.name)) {
                    feat0 = m.name;
                } else if (feat0 == null && isChatEnabled != null && !isChatEnabled.equals(m.name)
                        && callsMethodNamed(scanner, tcDesc, m, tcDesc, isChatEnabled)
                        && userConfigDesc != null && isPremiumMethod != null
                        && callsMethodNamed(scanner, tcDesc, m, userConfigDesc, isPremiumMethod)) {
                    feat0 = m.name;
                }
            } else if (m.paramDescs.length == 1 && "J".equals(m.paramDescs[0])) {
                if ("isFeatureAvailable".equals(m.name)) {
                    feat1 = m.name;
                } else if (feat1 == null && isChatEnabled != null
                        && callsMethodNamed(scanner, tcDesc, m, tcDesc, isChatEnabled)
                        && (m.readsFieldNamed("autotranslation")
                        || (userConfigDesc != null && isPremiumMethod != null
                        && callsMethodNamed(scanner, tcDesc, m, userConfigDesc, isPremiumMethod)))) {
                    feat1 = m.name;
                }
            }
        }
        if (feat0 != null) {
            ctx.addMethod("TranslateController", "isFeatureAvailable0", feat0);
        }
        if (feat1 != null) {
            ctx.addMethod("TranslateController", "isFeatureAvailable1", feat1);
        }

        if (msgObjDesc != null) {
            List<String> pushMethods = new ArrayList<>();
            for (DexScanner.MethodInfo m : scanner.getMethods(tcDesc)) {
                if (m.isStatic || !"V".equals(m.returnDesc) || m.paramDescs.length < 2) continue;
                if (!msgObjDesc.equals(m.paramDescs[0])) continue;
                if ("pushToTranslate".equals(m.name) || m.usesString("pending translation +")) {
                    if (!pushMethods.contains(m.name)) {
                        pushMethods.add(m.name);
                    }
                }
            }
            if (!pushMethods.isEmpty()) {
                ctx.addMethod("TranslateController", "pushToTranslateMethods", String.join(",", pushMethods));
            }
        }
    }

    private static boolean callsMethodNamed(
            DexScanner scanner,
            String ownerDesc,
            DexScanner.MethodInfo m,
            String targetOwnerDesc,
            String targetMethodName) {
        if (targetOwnerDesc == null || targetMethodName == null) return false;
        for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(ownerDesc, m.name, m.paramDescs, targetOwnerDesc)) {
            if (targetMethodName.equals(ref.name)) return true;
        }
        return false;
    }

    private static void resolveDialogCell(MappingContext ctx, DexScanner scanner, String msgObjDesc) {
        String dialogCellDesc = MappingContext.hasClass(scanner, "Lorg/telegram/ui/Cells/DialogCell;")
                ? "Lorg/telegram/ui/Cells/DialogCell;"
                : null;
        // Primary (Telegram 13.4+ R8 & obfuscated forks): structural DialogCell match
        if (dialogCellDesc == null && msgObjDesc != null) {
            final String dialogsActDesc = ctx.resolvedDescOrRaw(ClassNames.DIALOGS_ACTIVITY);
            dialogCellDesc = scanner.findClassByPredicate(null, (desc, fields, methods) -> {
                if (fields.size() < 100) return false;
                boolean hasMsgField = false;
                for (DexScanner.FieldInfo f : fields) {
                    if (!f.isStatic && msgObjDesc.equals(f.typeDesc)) {
                        hasMsgField = true;
                        break;
                    }
                }
                if (!hasMsgField) return false;
                boolean hasDialogsCtor = false;
                boolean hasBigLayout = false;
                for (DexScanner.MethodInfo m : methods) {
                    if ("<init>".equals(m.name) && m.paramDescs.length >= 2) {
                        boolean hasDa = false, hasCtx = false;
                        for (String p : m.paramDescs) {
                            if (dialogsActDesc.equals(p)) hasDa = true;
                            else if ("Landroid/content/Context;".equals(p)) hasCtx = true;
                        }
                        if (hasDa && hasCtx) hasDialogsCtor = true;
                    } else if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 0
                            && m.getInsnsSize() >= 2000) {
                        hasBigLayout = true;
                    }
                }
                return hasDialogsCtor && hasBigLayout;
            });
        }
        // Fallback for forks with custom DialogCell constructors (e.g. iMe)
        if (dialogCellDesc == null) {
            dialogCellDesc = scanner.findClassByPredicate(null, (desc, fields, methods) -> {
                for (DexScanner.MethodInfo m : methods) {
                    if (!m.isStatic && "setDialogCellDelegate".equals(m.name) && m.paramDescs.length == 1) {
                        return true;
                    }
                }
                return false;
            });
        }
        if (dialogCellDesc == null) return;
        ctx.addClass(ClassNames.DIALOG_CELL, dialogCellDesc);

        if (msgObjDesc != null) {
            String msgField = MappingContext.hasFieldNamed(scanner, dialogCellDesc, "message")
                    ? "message"
                    : scanner.findSingleField(dialogCellDesc, false, msgObjDesc);
            if (msgField != null) {
                ctx.addField("DialogCell", "message", msgField);
            }
        }
        if (MappingContext.hasZeroArgMethodNamed(scanner, dialogCellDesc, "buildLayout")) {
            ctx.addMethod("DialogCell", "buildLayout", "buildLayout");
        } else {
            DexScanner.MethodInfo best = null;
            for (DexScanner.MethodInfo m : scanner.getMethods(dialogCellDesc)) {
                if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 0
                        && m.getInsnsSize() >= 2000) {
                    if (best == null || m.getInsnsSize() > best.getInsnsSize()) {
                        best = m;
                    }
                }
            }
            if (best != null) {
                ctx.addMethod("DialogCell", "buildLayout", best.name);
            }
        }
    }

    private static void resolveChatMessageCellGroup(
            MappingContext ctx, DexScanner scanner, String chatMsgCellDesc, String msgObjDesc) {
        if (chatMsgCellDesc == null || msgObjDesc == null) return;
        if (MappingContext.hasFieldNamed(scanner, chatMsgCellDesc, "currentMessagesGroup")) {
            ctx.addField("ChatMessageCell", "currentMessagesGroup", "currentMessagesGroup");
            return;
        }
        // 1. Identify GroupedMessages descriptor from setMessageObject(MessageObject, GroupedMessages, Z, Z, ...)
        String groupDesc = null;
        for (DexScanner.MethodInfo m : scanner.getMethods(chatMsgCellDesc)) {
            if (m.isStatic || !"V".equals(m.returnDesc) || m.paramDescs.length < 5
                    || !msgObjDesc.equals(m.paramDescs[0])
                    || !"Z".equals(m.paramDescs[2]) || !"Z".equals(m.paramDescs[3])) {
                continue;
            }
            String cand = m.paramDescs[1];
            if (cand != null && cand.startsWith("L") && !cand.startsWith("Ljava/") && !cand.startsWith("Landroid/")) {
                groupDesc = cand;
                break;
            }
        }
        if (groupDesc == null) return;

        // 2. Disambiguate via zero-arg getter returning GroupedMessages (e.g. getCurrentMessagesGroup())
        for (DexScanner.MethodInfo m : scanner.getMethods(chatMsgCellDesc)) {
            if (!m.isStatic && m.paramDescs.length == 0 && groupDesc.equals(m.returnDesc)) {
                List<DexScanner.FieldInfo> reads = scanner.getReadInstanceFieldsInMethod(
                        chatMsgCellDesc, m.name, m.paramDescs, chatMsgCellDesc);
                for (DexScanner.FieldInfo rf : reads) {
                    if (groupDesc.equals(rf.typeDesc)) {
                        ctx.addField("ChatMessageCell", "currentMessagesGroup", rf.name);
                        return;
                    }
                }
            }
        }
    }

    private static void resolveChatMessageCellMediaOverlays(
            MappingContext ctx, DexScanner scanner, String chatMsgCellDesc, String msgObjDesc) {
        if (msgObjDesc != null) {
            for (DexScanner.MethodInfo m : scanner.getMethods(msgObjDesc)) {
                if (!m.isStatic && "J".equals(m.returnDesc) && m.paramDescs.length == 0
                        && "getSize".equals(m.name)) {
                    ctx.addMethod("MessageObject", "getSize", m.name);
                    break;
                }
            }
        }

        DexScanner.MethodInfo drawOverlaysMeth = findDrawOverlaysMethod(scanner, chatMsgCellDesc);
        if (drawOverlaysMeth != null) {
            ctx.addMethod("ChatMessageCell", "drawOverlays", drawOverlaysMeth.name);
        }

        String imageReceiverDesc = MappingContext.hasClass(scanner, "Lorg/telegram/messenger/ImageReceiver;")
                ? "Lorg/telegram/messenger/ImageReceiver;" : null;
        if (imageReceiverDesc != null) {
            ctx.addClass(ClassNames.IMAGE_RECEIVER, imageReceiverDesc);

            String photoImageField = null;
            for (DexScanner.FieldInfo f : scanner.getFields(chatMsgCellDesc)) {
                if (!f.isStatic && isImageReceiverOrSubclass(scanner, f.typeDesc, imageReceiverDesc)
                        && "photoImage".equals(f.name)) {
                    photoImageField = f.name;
                    break;
                }
            }
            if (photoImageField == null) {
                photoImageField = findPhotoImageFieldFromGetter(scanner, chatMsgCellDesc, imageReceiverDesc);
            }
            if (photoImageField != null) {
                ctx.addField("ChatMessageCell", "photoImage", photoImageField);
            }

            List<String> imageCoordsFields = resolveImageCoordsFields(scanner, imageReceiverDesc);
            if (imageCoordsFields != null) {
                ctx.addField("ImageReceiver", "imageX", imageCoordsFields.get(0));
                ctx.addField("ImageReceiver", "imageY", imageCoordsFields.get(1));
                ctx.addField("ImageReceiver", "imageW", imageCoordsFields.get(2));
                ctx.addField("ImageReceiver", "imageH", imageCoordsFields.get(3));
            }

            String isVisibleField = resolveImageReceiverVisibleField(scanner, imageReceiverDesc);
            if (isVisibleField != null) {
                ctx.addField("ImageReceiver", "isVisible", isVisibleField);
            }

            // ChatMessageCell#getAvatarImage() -> ImageReceiver (guards hasAvatar, insns >= 5)
            String avatarMethod = null;
            for (DexScanner.MethodInfo m : scanner.getMethods(chatMsgCellDesc)) {
                if (m.isStatic || m.paramDescs.length != 0 || !imageReceiverDesc.equals(m.returnDesc)) {
                    continue;
                }
                if ("getAvatarImage".equals(m.name)) {
                    avatarMethod = m.name;
                    break;
                }
                if (m.getInsnsSize() >= 5 && avatarMethod == null) {
                    avatarMethod = m.name;
                }
            }
            if (avatarMethod != null) {
                ctx.addMethod("ChatMessageCell", "getAvatarImage", avatarMethod);
            }
        }

        for (DexScanner.FieldInfo f : scanner.getFields(chatMsgCellDesc)) {
            if (!f.isStatic && "Z".equals(f.typeDesc) && "drawPhotoImage".equals(f.name)) {
                ctx.addField("ChatMessageCell", "drawPhotoImage", f.name);
                break;
            }
        }
        resolveChatMessageCellAudioDuration(ctx, scanner, chatMsgCellDesc);
        resolveChatMessageCellVideoOverlays(ctx, scanner, chatMsgCellDesc);
    }

    private static String findPhotoImageFieldFromGetter(
            DexScanner scanner, String chatMsgCellDesc, String imageReceiverDesc) {
        String strictSubclassMatch = null;
        for (DexScanner.MethodInfo m : scanner.getMethods(chatMsgCellDesc)) {
            if (m.isStatic || m.paramDescs.length != 0) continue;
            if ("getPhotoImage".equals(m.name)) {
                for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                        chatMsgCellDesc, m.name, m.paramDescs, chatMsgCellDesc)) {
                    if (isImageReceiverOrSubclass(scanner, rf.typeDesc, imageReceiverDesc)) {
                        return rf.name;
                    }
                }
            }
            if (strictSubclassMatch == null
                    && imageReceiverDesc.equals(m.returnDesc)
                    && m.getInsnsSize() <= 5) {
                List<DexScanner.FieldInfo> reads = scanner.getReadInstanceFieldsInMethod(
                        chatMsgCellDesc, m.name, m.paramDescs, chatMsgCellDesc);
                if (reads.size() == 1) {
                    DexScanner.FieldInfo rf = reads.get(0);
                    if (!imageReceiverDesc.equals(rf.typeDesc)
                            && scanner.isSubclassOf(rf.typeDesc, imageReceiverDesc)) {
                        strictSubclassMatch = rf.name;
                    }
                }
            }
        }
        return strictSubclassMatch;
    }

    private static boolean isImageReceiverOrSubclass(
            DexScanner scanner, String typeDesc, String imageReceiverDesc) {
        if (typeDesc == null || imageReceiverDesc == null) return false;
        return imageReceiverDesc.equals(typeDesc) || scanner.isSubclassOf(typeDesc, imageReceiverDesc);
    }

    private static void resolveChatMessageCellAudioDuration(
            MappingContext ctx,
            DexScanner scanner,
            String chatMsgCellDesc) {
        if (chatMsgCellDesc == null) return;
        DexScanner.MethodInfo uPmpMethod = null;
        for (DexScanner.MethodInfo m : scanner.getMethods(chatMsgCellDesc)) {
            if (m.isStatic || !"V".equals(m.returnDesc) || m.paramDescs.length != 0) continue;
            if ("updatePlayingMessageProgress".equals(m.name)) {
                uPmpMethod = m;
                break;
            }
            int insns = m.getInsnsSize();
            if (insns < 250 || insns > 1600) continue;
            int slCalls = 0;
            int ceilCalls = 0;
            int helperCalls = 0;
            for (DexScanner.MethodRef r : scanner.getCalledMethodsInMethod(chatMsgCellDesc, m.name, m.paramDescs, null)) {
                if ("Landroid/text/StaticLayout;".equals(r.ownerDesc) && "<init>".equals(r.name)) {
                    slCalls++;
                } else if ("Ljava/lang/Math;".equals(r.ownerDesc) && "ceil".equals(r.name)) {
                    ceilCalls++;
                } else if (chatMsgCellDesc.equals(r.ownerDesc)
                        && r.paramDescs.length == 2
                        && "Ljava/lang/String;".equals(r.paramDescs[0])
                        && "Landroid/text/TextPaint;".equals(r.paramDescs[1])) {
                    helperCalls++;
                }
            }
            if ((slCalls >= 3 && ceilCalls >= 3) || helperCalls >= 2) {
                uPmpMethod = m;
            }
        }
        if (uPmpMethod == null) return;
        ctx.addMethod("ChatMessageCell", "updatePlayingMessageProgress", uPmpMethod.name);

        Map<String, Integer> slWrites = new HashMap<>();
        Map<String, Integer> intWrites = new HashMap<>();
        String[] emptyParams = new String[0];
        collectDurationFieldWrites(scanner, chatMsgCellDesc, uPmpMethod.name, emptyParams, slWrites, intWrites);
        if (slWrites.isEmpty()) {
            for (DexScanner.MethodRef r : scanner.getCalledMethodsInMethod(chatMsgCellDesc, uPmpMethod.name, emptyParams, chatMsgCellDesc)) {
                if (r.paramDescs.length == 2
                        && "Ljava/lang/String;".equals(r.paramDescs[0])
                        && "Landroid/text/TextPaint;".equals(r.paramDescs[1])) {
                    collectDurationFieldWrites(scanner, chatMsgCellDesc, r.name, r.paramDescs, slWrites, intWrites);
                }
            }
        }

        String durationLayout = pickTopField(slWrites, 2, "durationLayout");
        if (durationLayout != null) {
            ctx.addField("ChatMessageCell", "durationLayout", durationLayout);
        }

        String timeWidthAudio = pickTopField(intWrites, 2, "timeWidthAudio");
        if (timeWidthAudio != null) {
            ctx.addField("ChatMessageCell", "timeWidthAudio", timeWidthAudio);
        }
    }

    private static void resolveChatMessageCellVideoOverlays(
            MappingContext ctx, DexScanner scanner, String chatMsgCellDesc) {
        if (chatMsgCellDesc == null) return;

        // 1. loadingProgressLayout: unique StaticLayout written in createLoadingProgressLayout(long, long)
        if (MappingContext.hasFieldNamed(scanner, chatMsgCellDesc, "loadingProgressLayout")) {
            ctx.addField("ChatMessageCell", "loadingProgressLayout", "loadingProgressLayout");
        } else {
            for (DexScanner.MethodInfo m : scanner.getMethods(chatMsgCellDesc)) {
                if (m.isStatic || !"V".equals(m.returnDesc) || m.paramDescs.length != 2
                        || !"J".equals(m.paramDescs[0]) || !"J".equals(m.paramDescs[1])) {
                    continue;
                }
                Set<String> sls = new HashSet<>();
                for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(
                        chatMsgCellDesc, m.name, m.paramDescs, chatMsgCellDesc)) {
                    if ("Landroid/text/StaticLayout;".equals(wf.typeDesc)) {
                        sls.add(wf.name);
                    }
                }
                if (sls.size() == 1) {
                    ctx.addField("ChatMessageCell", "loadingProgressLayout", sls.iterator().next());
                    break;
                }
            }
        }

        // 2. infoLayout: StaticLayout other than durationLayout written in updatePlayingMessageProgress()
        if (MappingContext.hasFieldNamed(scanner, chatMsgCellDesc, "infoLayout")) {
            ctx.addField("ChatMessageCell", "infoLayout", "infoLayout");
        } else {
            String uPmp = ctx.methodMap.get("ChatMessageCell#updatePlayingMessageProgress");
            String durationLayout = ctx.fieldMap.get("ChatMessageCell#durationLayout");
            if (uPmp != null) {
                Set<String> others = new HashSet<>();
                for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(
                        chatMsgCellDesc, uPmp, new String[0], chatMsgCellDesc)) {
                    if ("Landroid/text/StaticLayout;".equals(wf.typeDesc)
                            && !wf.name.equals(durationLayout)) {
                        others.add(wf.name);
                    }
                }
                if (others.size() == 1) {
                    ctx.addField("ChatMessageCell", "infoLayout", others.iterator().next());
                }
            }
        }

        // 3. autoPlayingMedia: unique boolean written in onSuccessDownload(String) (>200 insns)
        if (MappingContext.hasFieldNamed(scanner, chatMsgCellDesc, "autoPlayingMedia")) {
            ctx.addField("ChatMessageCell", "autoPlayingMedia", "autoPlayingMedia");
        } else {
            String autoPlay = null;
            for (DexScanner.MethodInfo m : scanner.getMethods(chatMsgCellDesc)) {
                if (m.isStatic || !"V".equals(m.returnDesc) || m.paramDescs.length != 1
                        || !"Ljava/lang/String;".equals(m.paramDescs[0])
                        || m.getInsnsSize() <= 200) {
                    continue;
                }
                Set<String> bools = new HashSet<>();
                for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(
                        chatMsgCellDesc, m.name, m.paramDescs, chatMsgCellDesc)) {
                    if ("Z".equals(wf.typeDesc)) {
                        bools.add(wf.name);
                    }
                }
                if (bools.size() == 1) {
                    autoPlay = bools.iterator().next();
                    if ("onSuccessDownload".equals(m.name)) break;
                }
            }
            if (autoPlay != null) {
                ctx.addField("ChatMessageCell", "autoPlayingMedia", autoPlay);
            }
        }

        // 4. videoInfoLayout: inner field Y of the [X, Y, Y, X] StaticLayout sandwich in View.onLayout
        if (MappingContext.hasFieldNamed(scanner, chatMsgCellDesc, "videoInfoLayout")) {
            ctx.addField("ChatMessageCell", "videoInfoLayout", "videoInfoLayout");
        } else {
            List<String> slWrites = new ArrayList<>();
            for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(
                    chatMsgCellDesc, "onLayout", new String[]{"Z", "I", "I", "I", "I"}, chatMsgCellDesc)) {
                if ("Landroid/text/StaticLayout;".equals(wf.typeDesc)) {
                    slWrites.add(wf.name);
                }
            }
            String videoInfo = extractVideoInfoLayoutFromOnLayoutWrites(slWrites);
            if (videoInfo != null) {
                ctx.addField("ChatMessageCell", "videoInfoLayout", videoInfo);
            }
        }
    }

    static String extractVideoInfoLayoutFromOnLayoutWrites(List<String> slWrites) {
        if (slWrites == null || slWrites.size() < 4) return null;
        for (int i = slWrites.size() - 4; i >= 0; i--) {
            String a = slWrites.get(i);
            String b = slWrites.get(i + 1);
            String c = slWrites.get(i + 2);
            String d = slWrites.get(i + 3);
            if (a != null && b != null && a.equals(d) && b.equals(c) && !a.equals(b)) {
                return b;
            }
        }
        return null;
    }

    private static void collectDurationFieldWrites(
            DexScanner scanner,
            String classDesc,
            String methodName,
            String[] paramDescs,
            Map<String, Integer> slWrites,
            Map<String, Integer> intWrites) {
        for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(classDesc, methodName, paramDescs, classDesc)) {
            if ("Landroid/text/StaticLayout;".equals(wf.typeDesc)) {
                Integer c = slWrites.get(wf.name);
                slWrites.put(wf.name, c == null ? 1 : c + 1);
            } else if ("I".equals(wf.typeDesc)) {
                Integer c = intWrites.get(wf.name);
                intWrites.put(wf.name, c == null ? 1 : c + 1);
            }
        }
    }

    private static String pickTopField(Map<String, Integer> counts, int minCount, String preferredName) {
        if (preferredName != null && counts.containsKey(preferredName)) {
            return preferredName;
        }
        String bestName = null;
        int bestCount = 0;
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            int count = entry.getValue();
            if (count >= minCount && count > bestCount) {
                bestCount = count;
                bestName = entry.getKey();
            }
        }
        return bestName;
    }

    private static DexScanner.MethodInfo findDrawOverlaysMethod(DexScanner scanner, String chatMsgCellDesc) {
        for (DexScanner.MethodInfo m : scanner.getMethods(chatMsgCellDesc)) {
            if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 1
                    && "Landroid/graphics/Canvas;".equals(m.paramDescs[0])
                    && "drawOverlays".equals(m.name)) {
                return m;
            }
        }
        // Fallback for R8-obfuscated builds: drawOverlays is the unique large (Canvas)V method calling elapsedRealtime
        for (DexScanner.MethodInfo m : scanner.getMethods(chatMsgCellDesc)) {
            if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 1
                    && "Landroid/graphics/Canvas;".equals(m.paramDescs[0])
                    && !"onDraw".equals(m.name) && !"draw".equals(m.name)
                    && m.getInsnsSize() > 500) {
                for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                        chatMsgCellDesc, m.name, m.paramDescs, "Landroid/os/SystemClock;")) {
                    if ("elapsedRealtime".equals(ref.name)) {
                        return m;
                    }
                }
            }
        }
        return null;
    }

    private static List<String> resolveImageCoordsFields(DexScanner scanner, String typeDesc) {
        if (typeDesc == null) return null;
        List<String> bestFields = null;
        int bestInsns = Integer.MAX_VALUE;
        for (DexScanner.MethodInfo m : scanner.getMethods(typeDesc)) {
            if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 4
                    && "F".equals(m.paramDescs[0]) && "F".equals(m.paramDescs[1])
                    && "F".equals(m.paramDescs[2]) && "F".equals(m.paramDescs[3])) {
                List<String> floatWrites = new ArrayList<>();
                for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(typeDesc, m.name, m.paramDescs, typeDesc)) {
                    if ("F".equals(wf.typeDesc) && !floatWrites.contains(wf.name)) {
                        floatWrites.add(wf.name);
                    }
                }
                if (floatWrites.size() < 4) continue;
                if ("setImageCoords".equals(m.name)) {
                    return floatWrites;
                }
                if (m.getInsnsSize() < bestInsns) {
                    bestInsns = m.getInsnsSize();
                    bestFields = floatWrites;
                }
            }
        }
        return bestFields;
    }

    private static String resolveImageReceiverVisibleField(DexScanner scanner, String imageReceiverDesc) {
        for (DexScanner.FieldInfo f : scanner.getFields(imageReceiverDesc)) {
            if (!f.isStatic && "Z".equals(f.typeDesc) && "isVisible".equals(f.name)) {
                return f.name;
            }
        }
        DexScanner.MethodInfo setVisibleMeth = null;
        for (DexScanner.MethodInfo m : scanner.getMethods(imageReceiverDesc)) {
            if (!m.isStatic && "V".equals(m.returnDesc) && m.paramDescs.length == 2
                    && "Z".equals(m.paramDescs[0]) && "Z".equals(m.paramDescs[1])) {
                if ("setVisible".equals(m.name)) {
                    setVisibleMeth = m;
                    break;
                }
                if (setVisibleMeth == null || m.getInsnsSize() > setVisibleMeth.getInsnsSize()) {
                    setVisibleMeth = m;
                }
            }
        }
        if (setVisibleMeth != null) {
            for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(
                    imageReceiverDesc, setVisibleMeth.name, setVisibleMeth.paramDescs, imageReceiverDesc)) {
                if ("Z".equals(wf.typeDesc)) {
                    return wf.name;
                }
            }
        }
        return null;
    }

    private static void resolveChatMessageCellForwardHeader(
            MappingContext ctx,
            DexScanner scanner,
            String chatMsgCellDesc,
            String msgObjDesc) {
        if (chatMsgCellDesc == null || msgObjDesc == null) return;

        String slArrField = scanner.findSingleField(chatMsgCellDesc, false, "[Landroid/text/StaticLayout;");
        if (slArrField != null) {
            ctx.addField("ChatMessageCell", "forwardedNameLayout", slArrField);
        }

        DexScanner.MethodInfo fwdTextMeth = null;
        for (DexScanner.MethodInfo m : scanner.getMethods(chatMsgCellDesc)) {
            if (!m.isStatic && "Ljava/lang/String;".equals(m.returnDesc)
                    && m.paramDescs.length == 1 && msgObjDesc.equals(m.paramDescs[0])) {
                if (m.usesString("PsaMessage_") || m.usesString("PsaMessageDefault")
                        || "getForwardedMessageText".equals(m.name)) {
                    fwdTextMeth = m;
                    break;
                }
            }
        }
        if (fwdTextMeth == null) return;

        ctx.addMethod("ChatMessageCell", "getForwardedMessageText", fwdTextMeth.name);
        for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                chatMsgCellDesc, fwdTextMeth.name, fwdTextMeth.paramDescs, chatMsgCellDesc)) {
            if ("Z".equals(rf.typeDesc)) {
                ctx.addField("ChatMessageCell", "hasPsaHint", rf.name);
                break;
            }
        }

        String msgDesc = ctx.resolvedDescOrRaw(ClassNames.MESSAGE);
        if (msgDesc != null) {
            List<DexScanner.FieldInfo> readMsgFields = scanner.getReadInstanceFieldsInMethod(
                    chatMsgCellDesc, fwdTextMeth.name, fwdTextMeth.paramDescs, msgDesc);
            if (!readMsgFields.isEmpty()) {
                DexScanner.FieldInfo fwdFromField = readMsgFields.get(0);
                String tlObjDesc = ctx.resolvedDescOrRaw(ClassNames.TL_OBJECT);
                TgnetMappingResolver.resolveMessageFwdHeader(
                        ctx, scanner, msgDesc, tlObjDesc, fwdFromField.name, fwdFromField.typeDesc);
            }
        }
    }

    private static boolean readsMessageField(
            DexScanner scanner, String ownerDesc, DexScanner.MethodInfo m,
            String tlMsgDesc, String fieldA, String fieldB) {
        if (tlMsgDesc == null || (fieldA == null && fieldB == null)) return false;
        for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(ownerDesc, m.name, m.paramDescs, tlMsgDesc)) {
            if ((fieldA != null && fieldA.equals(rf.name)) || (fieldB != null && fieldB.equals(rf.name))) {
                return true;
            }
        }
        return false;
    }

    private static void resolveObfuscatedNoForwardsMethods(
            MappingContext ctx, DexScanner scanner, String msgObjDesc, String chatActDesc) {
        String tlMsgDesc = ctx.resolvedDescOrRaw(ClassNames.MESSAGE);
        String msgNfField = ctx.fieldMap.get("TLRPC$Message#noforwards");
        if (tlMsgDesc == null || msgNfField == null) return;

        if (msgObjDesc != null && !ctx.methodMap.containsKey("MessageObject#canForwardMessage")) {
            DexScanner.MethodInfo bestCanFwd = null;
            for (DexScanner.MethodInfo m : scanner.getMethods(msgObjDesc)) {
                if (m.isStatic || !"Z".equals(m.returnDesc) || m.paramDescs.length != 0) continue;
                boolean readsNf = false;
                for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                        msgObjDesc, m.name, m.paramDescs, tlMsgDesc)) {
                    if (msgNfField.equals(rf.name) && "Z".equals(rf.typeDesc)) {
                        readsNf = true;
                        break;
                    }
                }
                if (readsNf && (bestCanFwd == null || m.getInsnsSize() < bestCanFwd.getInsnsSize())) {
                    bestCanFwd = m;
                }
            }
            if (bestCanFwd != null) {
                ctx.addMethod("MessageObject", "canForwardMessage", bestCanFwd.name);
            }
        }

        if (chatActDesc != null && !ctx.methodMap.containsKey("ChatActivity#hasSelectedNoforwardsMessage")) {
            DexScanner.MethodInfo bestHasNf = null;
            for (DexScanner.MethodInfo m : scanner.getMethods(chatActDesc)) {
                if (m.isStatic || !"Z".equals(m.returnDesc) || m.paramDescs.length != 0) continue;
                boolean readsNf = false;
                for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                        chatActDesc, m.name, m.paramDescs, tlMsgDesc)) {
                    if (msgNfField.equals(rf.name) && "Z".equals(rf.typeDesc)) {
                        readsNf = true;
                        break;
                    }
                }
                if (readsNf && (bestHasNf == null || m.getInsnsSize() < bestHasNf.getInsnsSize())) {
                    bestHasNf = m;
                }
            }
            if (bestHasNf != null) {
                ctx.addMethod("ChatActivity", "hasSelectedNoforwardsMessage", bestHasNf.name);
            }
        }
    }

    private static String resolveIsChatNoForwards(
            MappingContext ctx, DexScanner scanner, String msgCtrlDesc, String tlChatDesc) {
        if (msgCtrlDesc == null || tlChatDesc == null) return null;
        String mappedNf = ctx.fieldMap.get("TLRPC$Chat#noforwards");
        String namedMatch = null;
        int namedCount = 0;
        for (DexScanner.MethodInfo m : scanner.getMethods(msgCtrlDesc)) {
            if (!m.isStatic && "Z".equals(m.returnDesc) && m.paramDescs.length == 1
                    && tlChatDesc.equals(m.paramDescs[0])) {
                boolean readsNf = m.readsFieldNamed("noforwards");
                if (!readsNf && mappedNf != null) {
                    for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                            msgCtrlDesc, m.name, m.paramDescs, tlChatDesc)) {
                        if (mappedNf.equals(rf.name) && "Z".equals(rf.typeDesc)) {
                            readsNf = true;
                            break;
                        }
                    }
                }
                if (readsNf) {
                    if ("isChatNoForwards".equals(m.name)) return m.name;
                    namedMatch = m.name;
                    namedCount++;
                }
            }
        }
        return namedCount == 1 ? namedMatch : null;
    }

    private static String resolveIsUserNoForwards(
            MappingContext ctx, DexScanner scanner, String msgCtrlDesc, String userFullDesc) {
        if (msgCtrlDesc == null || userFullDesc == null) return null;
        String mappedPeer = ctx.fieldMap.get("TLRPC$UserFull#noforwards_peer_enabled");
        String mappedMy = ctx.fieldMap.get("TLRPC$UserFull#noforwards_my_enabled");
        String match = null;
        int count = 0;
        for (DexScanner.MethodInfo m : scanner.getMethods(msgCtrlDesc)) {
            if ("Z".equals(m.returnDesc) && m.paramDescs.length == 1
                    && userFullDesc.equals(m.paramDescs[0])) {
                boolean readsNf = m.readsFieldNamed("noforwards_peer_enabled")
                        || m.readsFieldNamed("noforwards_my_enabled");
                if (!readsNf && (mappedPeer != null || mappedMy != null)) {
                    for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                            msgCtrlDesc, m.name, m.paramDescs, userFullDesc)) {
                        if ("Z".equals(rf.typeDesc)
                                && ((mappedPeer != null && mappedPeer.equals(rf.name))
                                || (mappedMy != null && mappedMy.equals(rf.name)))) {
                            readsNf = true;
                            break;
                        }
                    }
                }
                if (readsNf) {
                    if ("isUserNoForwards".equals(m.name)) return m.name;
                    match = m.name;
                    count++;
                }
            }
        }
        return count == 1 ? match : null;
    }

    private static String resolveIsPeerNoForwards(
            DexScanner scanner,
            String msgCtrlDesc,
            String isChatNoForwardsM,
            String isUserNoForwardsM,
            String getUserFullM) {
        if (msgCtrlDesc == null) return null;
        for (DexScanner.MethodInfo m : scanner.getMethods(msgCtrlDesc)) {
            if (!m.isStatic && "isPeerNoForwards".equals(m.name)
                    && "Z".equals(m.returnDesc) && m.paramDescs.length == 1 && "J".equals(m.paramDescs[0])) {
                return m.name;
            }
        }
        if (isChatNoForwardsM == null || (isUserNoForwardsM == null && getUserFullM == null)) {
            return null;
        }
        DexScanner.MethodInfo best = null;
        for (DexScanner.MethodInfo m : scanner.getMethods(msgCtrlDesc)) {
            if (m.isStatic || !"Z".equals(m.returnDesc) || m.paramDescs.length != 1 || !"J".equals(m.paramDescs[0])) {
                continue;
            }
            boolean callsChatNf = false;
            boolean callsUserNf = false;
            for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                    msgCtrlDesc, m.name, m.paramDescs, msgCtrlDesc)) {
                if (isChatNoForwardsM.equals(ref.name)) callsChatNf = true;
                if ((isUserNoForwardsM != null && isUserNoForwardsM.equals(ref.name))
                        || (getUserFullM != null && getUserFullM.equals(ref.name))) {
                    callsUserNf = true;
                }
            }
            if (callsChatNf && callsUserNf
                    && (best == null || m.getInsnsSize() < best.getInsnsSize())) {
                best = m;
            }
        }
        return best != null ? best.name : null;
    }

    /**
     * Resolves {@code UserConfig.selectedAccount} while avoiding {@code MAX_ACCOUNT_COUNT} on forks
     * such as Plus Messenger where {@code MAX_ACCOUNT_COUNT} is a non-final static int read by
     * {@code getInstance(int)}.
     */
    private static String resolveSelectedAccountField(
            DexScanner scanner, String userConfigDesc, String getInstName) {
        if (scanner == null || userConfigDesc == null) return null;

        for (DexScanner.FieldInfo f : scanner.getFields(userConfigDesc)) {
            if (f.isStatic && "I".equals(f.typeDesc) && "selectedAccount".equals(f.name)) {
                return f.name;
            }
        }

        for (DexScanner.MethodInfo m : scanner.getMethods(userConfigDesc)) {
            if (m.codeOff != 0 && m.usesString("selectedAccount")) {
                for (DexScanner.FieldInfo wf : scanner.getWrittenStaticFieldsInMethod(
                        userConfigDesc, m.name, m.paramDescs, userConfigDesc)) {
                    if ("I".equals(wf.typeDesc)) {
                        return wf.name;
                    }
                }
            }
        }

        String single = scanner.findSingleField(userConfigDesc, true, "I");
        if (single != null) {
            return single;
        }

        Set<String> excludedMaxFields = new HashSet<>();
        String firstInstRead = null;
        if (getInstName != null) {
            for (DexScanner.FieldInfo rf : scanner.getReadStaticFieldsInMethod(
                    userConfigDesc, getInstName, new String[]{"I"}, userConfigDesc)) {
                if ("I".equals(rf.typeDesc)) {
                    excludedMaxFields.add(rf.name);
                    if (firstInstRead == null) {
                        firstInstRead = rf.name;
                    }
                }
            }
        }

        String launchActDesc = DexScanner.javaToDesc(ClassNames.LAUNCH_ACTIVITY);
        for (DexScanner.MethodInfo m : scanner.getMethods(launchActDesc)) {
            if (m.codeOff == 0) continue;
            for (DexScanner.FieldInfo wf : scanner.getWrittenStaticFieldsInMethod(
                    launchActDesc, m.name, m.paramDescs, userConfigDesc)) {
                if ("I".equals(wf.typeDesc) && !excludedMaxFields.contains(wf.name)) {
                    return wf.name;
                }
            }
        }

        for (DexScanner.MethodInfo m : scanner.getMethods(userConfigDesc)) {
            if (!m.isStatic || !"I".equals(m.returnDesc) || m.paramDescs.length != 0) continue;
            String candidate = null;
            boolean valid = true;
            for (DexScanner.FieldInfo rf : scanner.getReadStaticFieldsInMethod(
                    userConfigDesc, m.name, new String[0], userConfigDesc)) {
                if ("I".equals(rf.typeDesc) && !excludedMaxFields.contains(rf.name)) {
                    if (candidate == null) {
                        candidate = rf.name;
                    } else if (!candidate.equals(rf.name)) {
                        valid = false;
                        break;
                    }
                }
            }
            if (valid && candidate != null) {
                return candidate;
            }
        }

        return firstInstRead;
    }

    private static String resolveScrollToMessageIdMethod(DexScanner scanner, String chatActDesc) {
        if (MappingContext.hasMethodNamed(scanner, chatActDesc, "scrollToMessageId")) {
            return "scrollToMessageId";
        }
        String sixArg = scanner.findSingleMethod(chatActDesc, false, "V", "I", "I", "Z", "I", "Z", "I");
        if (sixArg != null) return sixArg;

        String reorderedSixArg = scanner.findSingleMethod(chatActDesc, false, "V", "I", "I", "I", "I", "Z", "Z");
        return reorderedSixArg;
    }

    private static String resolveJumpToDateMethod(DexScanner scanner, String chatActDesc, String msgCtrlDesc) {
        if (MappingContext.hasMethodNamed(scanner, chatActDesc, "jumpToDate")) {
            return "jumpToDate";
        }
        String match = null;
        for (DexScanner.MethodInfo m : scanner.getMethods(chatActDesc)) {
            if (m.isStatic || !"V".equals(m.returnDesc)
                    || m.paramDescs.length != 1 || !"I".equals(m.paramDescs[0])) {
                continue;
            }
            boolean callsLoadMessages = false;
            for (DexScanner.MethodRef ref : scanner.getCalledMethodsInMethod(
                    chatActDesc, m.name, m.paramDescs, msgCtrlDesc)) {
                if ("V".equals(ref.returnDesc) && ref.paramDescs.length >= 10) {
                    callsLoadMessages = true;
                    break;
                }
            }
            if (callsLoadMessages) {
                if (match != null && !match.equals(m.name)) {
                    return null;
                }
                match = m.name;
            }
        }
        return match;
    }

    static void resolveLoggingHooks(MappingContext ctx, DexScanner scanner) {
        String fileLogDesc = MappingContext.hasClass(scanner, "Lorg/telegram/messenger/FileLog;")
                ? "Lorg/telegram/messenger/FileLog;"
                : scanner.findClassByStrings("", null, "-----start log ");
        String getInstanceMethod = null;
        String initMethod = null;
        if (fileLogDesc != null) {
            ctx.addClass(ClassNames.FILE_LOG, fileLogDesc);

            getInstanceMethod = MappingContext.hasZeroArgMethodNamed(scanner, fileLogDesc, "getInstance")
                    ? "getInstance"
                    : scanner.findSingleMethod(fileLogDesc, true, fileLogDesc);
            if (getInstanceMethod != null) {
                ctx.addMethod("FileLog", "getInstance", getInstanceMethod);
            }

            String instanceField = MappingContext.hasFieldNamed(scanner, fileLogDesc, "Instance")
                    ? "Instance"
                    : scanner.findSingleField(fileLogDesc, true, fileLogDesc);
            if (instanceField != null) {
                ctx.addField("FileLog", "Instance", instanceField);
            }

            initMethod = MappingContext.hasZeroArgMethodNamed(scanner, fileLogDesc, "init")
                    ? "init"
                    : scanner.findMethodByString(fileLogDesc, "-----start log ", false, "V");
            if (initMethod != null) {
                ctx.addMethod("FileLog", "init", initMethod);
            }
        }

        String buildVarsDesc = MappingContext.hasClass(scanner, "Lorg/telegram/messenger/BuildVars;")
                ? "Lorg/telegram/messenger/BuildVars;"
                : scanner.findClassByStrings("", null,
                        "https://play.google.com/store/apps/details?id=org.telegram.messenger");
        String logsEnabledField = null;
        if (buildVarsDesc != null) {
            logsEnabledField = MappingContext.hasFieldNamed(scanner, buildVarsDesc, "LOGS_ENABLED")
                    ? "LOGS_ENABLED"
                    : resolveReadStaticBoolField(scanner, fileLogDesc, getInstanceMethod, buildVarsDesc);
        }
        // Fallback when Play Store URL differs (Nicegram, Mercurygram, Momogram, Nagram) or BuildVars.LOGS_ENABLED was moved/repackaged:
        // FileLog.getInstance() reads a single external static boolean field (BuildVars.LOGS_ENABLED).
        if ((buildVarsDesc == null || logsEnabledField == null) && fileLogDesc != null && getInstanceMethod != null) {
            DexScanner.FieldInfo extBool = null;
            boolean ambiguous = false;
            for (DexScanner.FieldInfo rf : scanner.getReadStaticFieldsInMethod(
                    fileLogDesc, getInstanceMethod, new String[0], null)) {
                if (!"Z".equals(rf.typeDesc) || rf.ownerDesc == null || fileLogDesc.equals(rf.ownerDesc)
                        || rf.ownerDesc.startsWith("Ljava/")
                        || rf.ownerDesc.startsWith("Landroid/")
                        || rf.ownerDesc.startsWith("Landroidx/")) {
                    continue;
                }
                if (extBool == null) {
                    extBool = rf;
                } else if (!extBool.ownerDesc.equals(rf.ownerDesc) || !extBool.name.equals(rf.name)) {
                    ambiguous = true;
                    break;
                }
            }
            if (!ambiguous && extBool != null) {
                if (buildVarsDesc == null
                        || !hasStaticBoolField(scanner, buildVarsDesc)
                        || hasNoInstanceFields(scanner, extBool.ownerDesc)) {
                    buildVarsDesc = extBool.ownerDesc;
                    logsEnabledField = extBool.name;
                }
            }
        }
        if (buildVarsDesc != null) {
            ctx.addClass(ClassNames.BUILD_VARS, buildVarsDesc);
            if (logsEnabledField != null) {
                ctx.addField("BuildVars", "LOGS_ENABLED", logsEnabledField);
            }
        }
    }

    private static String resolveUniqueWrittenLongField(
            DexScanner scanner, String callerDesc, DexScanner.MethodInfo method, String targetDesc) {
        if (callerDesc == null || method == null || targetDesc == null) return null;
        String match = null;
        for (DexScanner.FieldInfo wf : scanner.getWrittenFieldsInMethod(
                callerDesc, method.name, method.paramDescs, targetDesc)) {
            if ("J".equals(wf.typeDesc)) {
                if (match != null && !match.equals(wf.name)) {
                    return null;
                }
                match = wf.name;
            }
        }
        return match;
    }

    private static String resolveReadStaticBoolField(
            DexScanner scanner, String callerDesc, String methodName, String targetDesc) {
        if (callerDesc == null || methodName == null || targetDesc == null) return null;
        String match = null;
        for (DexScanner.FieldInfo rf : scanner.getReadStaticFieldsInMethod(
                callerDesc, methodName, new String[0], targetDesc)) {
            if ("Z".equals(rf.typeDesc)) {
                if (match != null && !match.equals(rf.name)) {
                    return null;
                }
                match = rf.name;
            }
        }
        return match;
    }

    private static boolean hasStaticBoolField(DexScanner scanner, String classDesc) {
        if (classDesc == null) return false;
        for (DexScanner.FieldInfo f : scanner.getFields(classDesc)) {
            if (f.isStatic && "Z".equals(f.typeDesc)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasNoInstanceFields(DexScanner scanner, String classDesc) {
        if (classDesc == null) return false;
        List<DexScanner.FieldInfo> fields = scanner.getFields(classDesc);
        if (fields.isEmpty()) return false;
        for (DexScanner.FieldInfo f : fields) {
            if (!f.isStatic) {
                return false;
            }
        }
        return true;
    }

    /**
     * Resolves {@code ChatActivity.chatAdapter}, {@code ChatActivity.messages},
     * {@code ChatActivity.endReached}, {@code ChatActivity$ChatActivityAdapter#getMessages()},
     * and {@code ChatActivity$ChatActivityAdapter#notifyDataSetChanged(boolean)} for true
     * data-level {@code MODE_HIDE} feed pruning across both unobfuscated forks and R8 builds.
     */
    private static void resolveChatActivityFeedAdapter(
            MappingContext ctx, DexScanner scanner, String chatActDesc) {
        if (chatActDesc == null) return;

        String adapterField = null;
        String adapterDesc = null;
        String getMessagesMethod = null;
        String messagesField = null;

        for (DexScanner.FieldInfo f : scanner.getFields(chatActDesc)) {
            if (f.isStatic || f.typeDesc == null || !f.typeDesc.startsWith("L")
                    || f.typeDesc.startsWith("Ljava/") || f.typeDesc.startsWith("Landroid/")) {
                continue;
            }
            List<DexScanner.FieldInfo> afs = scanner.getFields(f.typeDesc);
            if (afs == null || afs.isEmpty()) continue;

            boolean hasOuter = false;
            int arrayListCount = 0;
            for (DexScanner.FieldInfo af : afs) {
                if (af.isStatic) continue;
                if (chatActDesc.equals(af.typeDesc)) hasOuter = true;
                if ("Ljava/util/ArrayList;".equals(af.typeDesc)) arrayListCount++;
            }
            if (!hasOuter || arrayListCount < 2) continue;

            DexScanner.MethodInfo matchedGetMsgs = null;
            for (DexScanner.MethodInfo m : scanner.getMethods(f.typeDesc)) {
                if (!m.isStatic && m.paramDescs.length == 0
                        && "Ljava/util/ArrayList;".equals(m.returnDesc)
                        && m.getInsnsSize() >= 10 && m.getInsnsSize() <= 35) {
                    matchedGetMsgs = m;
                    if ("getMessages".equals(m.name)) break;
                }
            }
            if (matchedGetMsgs == null) continue;

            adapterField = f.name;
            adapterDesc = f.typeDesc;
            getMessagesMethod = matchedGetMsgs.name;
            // Inside ChatActivityAdapter#getMessages(), the single instance field read on
            // ChatActivity is ChatActivity.messages (note: some forks subclass ArrayList).
            for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                    adapterDesc, matchedGetMsgs.name, matchedGetMsgs.paramDescs, chatActDesc)) {
                messagesField = rf.name;
                break;
            }
            break;
        }

        if (messagesField == null) {
            for (DexScanner.FieldInfo f : scanner.getFields(chatActDesc)) {
                if (!f.isStatic && "messages".equals(f.name)) {
                    messagesField = f.name;
                    break;
                }
            }
        }

        if (adapterField != null) {
            ctx.addField("ChatActivity", "chatAdapter", adapterField);
        }
        if (messagesField != null) {
            ctx.addField("ChatActivity", "messages", messagesField);
        }
        if (adapterDesc == null) return;

        ctx.addClass("org.telegram.ui.ChatActivity$ChatActivityAdapter", adapterDesc);
        if (getMessagesMethod != null) {
            ctx.addMethod("ChatActivityAdapter", "getMessages", getMessagesMethod);
        }

        DexScanner.MethodInfo ndscMethod = null;
        for (DexScanner.MethodInfo m : scanner.getMethods(adapterDesc)) {
            if (!m.isStatic && "V".equals(m.returnDesc)
                    && m.paramDescs.length == 1 && "Z".equals(m.paramDescs[0])
                    && m.getInsnsSize() >= 100 && m.getInsnsSize() <= 300) {
                ndscMethod = m;
                if ("notifyDataSetChanged".equals(m.name)) break;
            }
        }
        if (ndscMethod != null) {
            ctx.addMethod("ChatActivityAdapter", "notifyDataSetChangedBool", ndscMethod.name);
        }

        // Resolve ChatActivity.endReached ([Z): prefer literal field name on unobfuscated forks,
        // otherwise read the unique [Z field accessed on ChatActivity inside notifyDataSetChanged(Z).
        String endReachedField = null;
        for (DexScanner.FieldInfo ef : scanner.getFields(chatActDesc)) {
            if (!ef.isStatic && "endReached".equals(ef.name) && "[Z".equals(ef.typeDesc)) {
                endReachedField = ef.name;
                break;
            }
        }
        if (endReachedField == null && ndscMethod != null) {
            for (DexScanner.FieldInfo rf : scanner.getReadInstanceFieldsInMethod(
                    adapterDesc, ndscMethod.name, ndscMethod.paramDescs, chatActDesc)) {
                if ("[Z".equals(rf.typeDesc)) {
                    endReachedField = rf.name;
                    break;
                }
            }
        }
        if (endReachedField != null) {
            ctx.addField("ChatActivity", "endReached", endReachedField);
        }
    }

}
